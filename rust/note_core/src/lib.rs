//! MalNote core engine.
//!
//! SQLite (WAL + FTS5) storage for notes/pages/tags/attachments, exposed to
//! Kotlin over UniFFI. Media bytes never cross the FFI boundary: attachments
//! are files under `media_dir`, the DB only stores their file names.

pub mod models;
pub use models::*;

use std::collections::{HashMap, HashSet};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};

use rusqlite::{params, params_from_iter, Connection};
use rusqlite::types::Value;

uniffi::setup_scaffolding!();

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

fn new_id() -> String {
    uuid::Uuid::new_v4().to_string()
}

const SCHEMA: &str = "
PRAGMA journal_mode=WAL;
PRAGMA synchronous=NORMAL;
PRAGMA foreign_keys=ON;
PRAGMA cache_size=-2000;
PRAGMA temp_store=MEMORY;

CREATE TABLE IF NOT EXISTS folders (
    id         TEXT PRIMARY KEY,
    parent_id  TEXT,
    name       TEXT NOT NULL,
    sort_order INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS notes (
    id          TEXT PRIMARY KEY,
    folder_id   TEXT,
    title       TEXT NOT NULL DEFAULT '',
    title_manual INTEGER NOT NULL DEFAULT 0,
    is_starred  INTEGER NOT NULL DEFAULT 0,
    is_deleted  INTEGER NOT NULL DEFAULT 0,
    page_count  INTEGER NOT NULL DEFAULT 0,
    template    TEXT NOT NULL DEFAULT 'blank',
    font_size   INTEGER NOT NULL DEFAULT 17,
    font_family TEXT NOT NULL DEFAULT 'sans',
    text_align  TEXT NOT NULL DEFAULT 'start',
    is_bold     INTEGER NOT NULL DEFAULT 0,
    created_at  INTEGER NOT NULL,
    updated_at  INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_notes_updated ON notes(updated_at DESC);
CREATE INDEX IF NOT EXISTS idx_notes_folder  ON notes(folder_id, updated_at DESC);

CREATE TABLE IF NOT EXISTS pages (
    id           TEXT PRIMARY KEY,
    note_id      TEXT NOT NULL REFERENCES notes(id) ON DELETE CASCADE,
    page_index   INTEGER NOT NULL,
    body_text    TEXT NOT NULL DEFAULT '',
    strokes_json TEXT,
    updated_at   INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_pages_note ON pages(note_id, page_index);

CREATE TABLE IF NOT EXISTS attachments (
    id          TEXT PRIMARY KEY,
    note_id     TEXT NOT NULL REFERENCES notes(id) ON DELETE CASCADE,
    page_id     TEXT,
    kind        TEXT NOT NULL,
    rel_path    TEXT NOT NULL,
    mime        TEXT NOT NULL DEFAULT '',
    size_bytes  INTEGER NOT NULL DEFAULT 0,
    width       INTEGER NOT NULL DEFAULT 0,
    height      INTEGER NOT NULL DEFAULT 0,
    duration_ms INTEGER
);
CREATE INDEX IF NOT EXISTS idx_attachments_note ON attachments(note_id);

CREATE TABLE IF NOT EXISTS tags (
    id   TEXT PRIMARY KEY,
    name TEXT NOT NULL UNIQUE
);

CREATE TABLE IF NOT EXISTS note_tags (
    note_id TEXT NOT NULL REFERENCES notes(id) ON DELETE CASCADE,
    tag_id  TEXT NOT NULL REFERENCES tags(id) ON DELETE CASCADE,
    PRIMARY KEY (note_id, tag_id)
);

CREATE VIRTUAL TABLE IF NOT EXISTS notes_fts USING fts5(
    title, body_text, note_id UNINDEXED
);
";

#[derive(uniffi::Object)]
pub struct NoteCore {
    db: Mutex<Connection>,
    media_dir: PathBuf,
    /// note_id -> stack of (page_id, previous body_text)
    undo_stack: Mutex<HashMap<String, Vec<(String, String)>>>,
    redo_stack: Mutex<HashMap<String, Vec<(String, String)>>>,
}

// ---------------------------------------------------------------------------
// Internal helpers (not exported)
// ---------------------------------------------------------------------------

impl NoteCore {
    fn lock(&self) -> NoteResult<std::sync::MutexGuard<'_, Connection>> {
        self.db
            .lock()
            .map_err(|_| NoteError::Db { msg: "db mutex poisoned".into() })
    }

    /// Add columns introduced after the first release to existing databases.
    fn migrate(conn: &Connection) -> NoteResult<()> {
        let mut existing: HashSet<String> = HashSet::new();
        {
            let mut stmt = conn.prepare("PRAGMA table_info(notes)")?;
            let mut rows = stmt.query([])?;
            while let Some(row) = rows.next()? {
                existing.insert(row.get(1)?);
            }
        }
        let additions = [
            ("title_manual", "ALTER TABLE notes ADD COLUMN title_manual INTEGER NOT NULL DEFAULT 0"),
            ("font_size", "ALTER TABLE notes ADD COLUMN font_size INTEGER NOT NULL DEFAULT 17"),
            ("font_family", "ALTER TABLE notes ADD COLUMN font_family TEXT NOT NULL DEFAULT 'sans'"),
            ("text_align", "ALTER TABLE notes ADD COLUMN text_align TEXT NOT NULL DEFAULT 'start'"),
            ("is_bold", "ALTER TABLE notes ADD COLUMN is_bold INTEGER NOT NULL DEFAULT 0"),
        ];
        for (col, ddl) in additions {
            if !existing.contains(col) {
                conn.execute(ddl, [])?;
            }
        }
        Ok(())
    }

    fn ensure_note(conn: &Connection, note_id: &str) -> NoteResult<()> {
        let exists: bool = conn.query_row(
            "SELECT EXISTS(SELECT 1 FROM notes WHERE id=?1 AND is_deleted=0)",
            params![note_id],
            |r| r.get(0),
        )?;
        if exists { Ok(()) } else {
            Err(NoteError::NotFound { msg: format!("note {note_id}") })
        }
    }

    fn refresh_page_count(conn: &Connection, note_id: &str) -> NoteResult<()> {
        conn.execute(
            "UPDATE notes SET page_count=(SELECT COUNT(*) FROM pages WHERE note_id=?1) WHERE id=?1",
            params![note_id],
        )?;
        Ok(())
    }

    fn rebuild_fts(conn: &Connection, note_id: &str) -> NoteResult<()> {
        let title: String = conn.query_row(
            "SELECT title FROM notes WHERE id=?1", params![note_id], |r| r.get(0))?;
        let mut stmt = conn.prepare(
            "SELECT body_text FROM pages WHERE note_id=?1 ORDER BY page_index")?;
        let body: String = stmt
            .query_map(params![note_id], |r| r.get::<_, String>(0))?
            .collect::<Result<Vec<_>, _>>()
            .map_err(NoteError::from)?
            .join("\n");
        drop(stmt);
        conn.execute("DELETE FROM notes_fts WHERE note_id=?1", params![note_id])?;
        conn.execute(
            "INSERT INTO notes_fts(title, body_text, note_id) VALUES (?1, ?2, ?3)",
            params![title, body, note_id],
        )?;
        Ok(())
    }

    fn page_by_id(conn: &Connection, note_id: &str, page_id: &str) -> NoteResult<PageDto> {
        conn.query_row(
            "SELECT id, note_id, page_index, body_text, strokes_json, updated_at \
             FROM pages WHERE id=?1 AND note_id=?2",
            params![page_id, note_id],
            |r| Ok(PageDto {
                id: r.get(0)?,
                note_id: r.get(1)?,
                page_index: r.get(2)?,
                body_text: r.get(3)?,
                strokes_json: r.get(4)?,
                updated_at: r.get(5)?,
            }),
        )
        .map_err(|e| match e {
            rusqlite::Error::QueryReturnedNoRows =>
                NoteError::NotFound { msg: format!("page {page_id}") },
            other => other.into(),
        })
    }

    /// Write text without touching the undo stacks; also derives the note
    /// title from the first line of page 0.
    fn apply_text(
        conn: &Connection,
        note_id: &str,
        page_id: &str,
        text: &str,
    ) -> NoteResult<PageDto> {
        let now = now_ms();
        conn.execute(
            "UPDATE pages SET body_text=?1, updated_at=?2 WHERE id=?3 AND note_id=?4",
            params![text, now, page_id, note_id],
        )?;
        let page_index: i64 = conn.query_row(
            "SELECT page_index FROM pages WHERE id=?1", params![page_id], |r| r.get(0))?;
        if page_index == 0 {
            let manual: i64 = conn.query_row(
                "SELECT title_manual FROM notes WHERE id=?1",
                params![note_id],
                |r| r.get(0),
            )?;
            if manual == 0 {
                // Follow the first non-empty line; clear the title when the
                // page becomes empty so stale auto-titles do not linger.
                let title: String = text
                    .lines()
                    .find(|l| !l.trim().is_empty())
                    .map(|l| l.trim().chars().take(120).collect())
                    .unwrap_or_default();
                conn.execute(
                    "UPDATE notes SET title=?1 WHERE id=?2", params![title, note_id])?;
            }
        }
        conn.execute(
            "UPDATE notes SET updated_at=?1 WHERE id=?2", params![now, note_id])?;
        Self::rebuild_fts(conn, note_id)?;
        Self::page_by_id(conn, note_id, page_id)
    }

    fn auto_title_for(conn: &Connection, note_id: &str) -> NoteResult<String> {
        let body: String = conn.query_row(
            "SELECT COALESCE((SELECT body_text FROM pages WHERE note_id=?1 AND page_index=0), '')",
            params![note_id],
            |r| r.get(0),
        )?;
        Ok(body
            .lines()
            .find(|l| !l.trim().is_empty())
            .map(|l| l.trim().chars().take(120).collect())
            .unwrap_or_default())
    }

    fn first_page_id(conn: &Connection, note_id: &str) -> Option<String> {
        conn.query_row(
            "SELECT id FROM pages WHERE note_id=?1 ORDER BY page_index LIMIT 1",
            params![note_id],
            |r| r.get::<_, String>(0),
        )
        .ok()
    }

    fn sanitize_fts_query(query: &str) -> String {
        query
            .split_whitespace()
            .map(|t| t.trim_matches(|c: char| !c.is_alphanumeric() && c != '_'))
            .filter(|t| !t.is_empty())
            // Doubling " keeps user text inside an FTS5 quoted phrase valid.
            .map(|t| format!("\"{}\"*", t.replace('"', "\"\"")))
            .collect::<Vec<_>>()
            .join(" AND ")
    }
}

// ---------------------------------------------------------------------------
// Exported FFI surface
// ---------------------------------------------------------------------------

#[uniffi::export]
impl NoteCore {
    #[uniffi::constructor]
    pub fn new(db_path: String, media_dir: String) -> NoteResult<Arc<Self>> {
        let media_dir = PathBuf::from(&media_dir);
        std::fs::create_dir_all(&media_dir)?;
        if let Some(parent) = Path::new(&db_path).parent() {
            if !parent.as_os_str().is_empty() {
                std::fs::create_dir_all(parent)?;
            }
        }
        let conn = Connection::open(&db_path)?;
        conn.execute_batch(SCHEMA)?;
        Self::migrate(&conn)?;
        Ok(Arc::new(Self {
            db: Mutex::new(conn),
            media_dir,
            undo_stack: Mutex::new(HashMap::new()),
            redo_stack: Mutex::new(HashMap::new()),
        }))
    }

    pub fn create_note(
        &self,
        folder_id: Option<String>,
        title: String,
    ) -> NoteResult<String> {
        let conn = self.lock()?;
        let id = new_id();
        let now = now_ms();
        let trimmed = title.trim();
        let manual = if trimmed.is_empty() { 0 } else { 1 };
        conn.execute(
            "INSERT INTO notes(id, folder_id, title, title_manual, created_at, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?5)",
            params![id, folder_id, trimmed, manual, now],
        )?;
        let page_id = new_id();
        conn.execute(
            "INSERT INTO pages(id, note_id, page_index, body_text, updated_at)
             VALUES (?1, ?2, 0, '', ?3)",
            params![page_id, id, now],
        )?;
        Self::refresh_page_count(&conn, &id)?;
        Self::rebuild_fts(&conn, &id)?;
        Ok(id)
    }

    #[allow(clippy::too_many_arguments)]
    pub fn list_notes(
        &self,
        folder_id: Option<String>,
        query: Option<String>,
        tag_id: Option<String>,
        sort_field: SortField,
        direction: SortDirection,
        cursor_value: Option<String>,
        cursor_id: Option<String>,
        limit: i64,
    ) -> NoteResult<ListResult> {
        let conn = self.lock()?;
        let sort_col = match sort_field {
            SortField::UpdatedAt => "updated_at",
            SortField::CreatedAt => "created_at",
            SortField::Title => "title",
        };
        let dir_sql = match direction {
            SortDirection::Asc => "ASC",
            SortDirection::Desc => "DESC",
        };
        let cmp = match direction {
            SortDirection::Asc => ">",
            SortDirection::Desc => "<",
        };

        let build = |with_cursor: bool| -> (String, Vec<Value>) {
            let mut conds: Vec<String> = vec!["notes.is_deleted=0".to_string()];
            let mut values: Vec<Value> = Vec::new();
            if let Some(fid) = &folder_id {
                conds.push("notes.folder_id=?".to_string());
                values.push(Value::Text(fid.clone()));
            }
            if let Some(q) = query.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
                let expr = Self::sanitize_fts_query(q);
                if expr.is_empty() {
                    // Query had no searchable tokens (only punctuation): match nothing
                    // instead of passing an empty MATCH expression to FTS5.
                    conds.push("0".to_string());
                } else {
                    conds.push(
                        "notes.id IN (SELECT note_id FROM notes_fts WHERE notes_fts MATCH ?)"
                            .to_string(),
                    );
                    values.push(Value::Text(expr));
                }
            }
            if let Some(tid) = &tag_id {
                conds.push(
                    "EXISTS(SELECT 1 FROM note_tags nt WHERE nt.note_id=notes.id AND nt.tag_id=?)"
                        .to_string(),
                );
                values.push(Value::Text(tid.clone()));
            }
            if with_cursor {
                if let (Some(cv), Some(cid)) = (&cursor_value, &cursor_id) {
                    conds.push(format!(
                        "({sort_col} {cmp} ? OR ({sort_col} = ? AND notes.id {cmp} ?))"
                    ));
                    values.push(Value::Text(cv.clone()));
                    values.push(Value::Text(cv.clone()));
                    values.push(Value::Text(cid.clone()));
                }
            }
            (conds.join(" AND "), values)
        };

        let (where_total, total_values) = build(false);
        let total: i64 = conn.query_row(
            &format!("SELECT COUNT(*) FROM notes WHERE {where_total}"),
            params_from_iter(total_values),
            |r| r.get(0),
        )?;

        let page_limit = limit.clamp(1, 1000);
        let (where_sql, mut values) = build(true);
        // Fetch one extra row to know whether another page exists without
        // relying on the total count (which ignores the cursor).
        values.push(Value::Integer(page_limit + 1));
        let sql = format!(
            "SELECT notes.id, notes.title, notes.folder_id, notes.is_starred, \
                    notes.page_count, notes.created_at, notes.updated_at, \
                    (SELECT p.id FROM pages p WHERE p.note_id=notes.id ORDER BY p.page_index LIMIT 1), \
                    (SELECT substr(p.body_text, 1, 240) FROM pages p WHERE p.note_id=notes.id ORDER BY p.page_index LIMIT 1) \
             FROM notes WHERE {where_sql} \
             ORDER BY {sort_col} {dir_sql}, notes.id {dir_sql} LIMIT ?"
        );
        let mut stmt = conn.prepare(&sql)?;
        let mut items: Vec<NoteSummary> = stmt
            .query_map(params_from_iter(values), |r| {
                Ok(NoteSummary {
                    id: r.get(0)?,
                    title: r.get(1)?,
                    folder_id: r.get(2)?,
                    is_starred: r.get::<_, i64>(3)? != 0,
                    page_count: r.get(4)?,
                    created_at: r.get(5)?,
                    updated_at: r.get(6)?,
                    thumb_page_id: r.get(7)?,
                    preview_text: r.get::<_, Option<String>>(8)?.unwrap_or_default(),
                })
            })?
            .collect::<Result<Vec<_>, _>>()?;
        let has_more = items.len() as i64 > page_limit;
        if has_more {
            items.truncate(page_limit as usize);
        }
        Ok(ListResult { items, total, has_more })
    }

    pub fn count_notes(&self, folder_id: Option<String>) -> NoteResult<i64> {
        let conn = self.lock()?;
        match folder_id {
            Some(fid) => conn.query_row(
                "SELECT COUNT(*) FROM notes WHERE is_deleted=0 AND folder_id=?1",
                params![fid], |r| r.get(0)).map_err(Into::into),
            None => conn.query_row(
                "SELECT COUNT(*) FROM notes WHERE is_deleted=0",
                [], |r| r.get::<_, i64>(0)).map_err(Into::into),
        }
    }

    pub fn get_note(&self, note_id: String) -> NoteResult<NoteDetail> {
        let conn = self.lock()?;
        Self::ensure_note(&conn, &note_id)?;
        let mut detail: NoteDetail = conn.query_row(
            "SELECT id, title, folder_id, is_starred, template, font_size, font_family, \
                    text_align, is_bold, page_count, created_at, updated_at \
             FROM notes WHERE id=?1",
            params![note_id],
            |r| Ok(NoteDetail {
                id: r.get(0)?,
                title: r.get(1)?,
                folder_id: r.get(2)?,
                is_starred: r.get::<_, i64>(3)? != 0,
                template: r.get(4)?,
                font_size: r.get(5)?,
                font_family: r.get(6)?,
                text_align: r.get(7)?,
                is_bold: r.get::<_, i64>(8)? != 0,
                page_count: r.get(9)?,
                created_at: r.get(10)?,
                updated_at: r.get(11)?,
                pages: Vec::new(),
                attachments: Vec::new(),
                tags: Vec::new(),
            }),
        )?;
        {
            let mut stmt = conn.prepare(
                "SELECT id, note_id, page_index, body_text, strokes_json, updated_at \
                 FROM pages WHERE note_id=?1 ORDER BY page_index")?;
            detail.pages = stmt.query_map(params![note_id], |r| Ok(PageDto {
                id: r.get(0)?, note_id: r.get(1)?, page_index: r.get(2)?,
                body_text: r.get(3)?, strokes_json: r.get(4)?, updated_at: r.get(5)?,
            }))?.collect::<Result<Vec<_>, _>>()?;
        }
        {
            let mut stmt = conn.prepare(
                "SELECT id, note_id, page_id, kind, rel_path, mime, size_bytes, width, height, duration_ms \
                 FROM attachments WHERE note_id=?1 ORDER BY rowid")?;
            detail.attachments = stmt.query_map(params![note_id], |r| Ok(AttachmentDto {
                id: r.get(0)?, note_id: r.get(1)?, page_id: r.get(2)?, kind: r.get(3)?,
                rel_path: r.get(4)?, mime: r.get(5)?, size_bytes: r.get(6)?,
                width: r.get(7)?, height: r.get(8)?, duration_ms: r.get(9)?,
            }))?.collect::<Result<Vec<_>, _>>()?;
        }
        {
            let mut stmt = conn.prepare(
                "SELECT t.id, t.name FROM tags t JOIN note_tags nt ON nt.tag_id=t.id \
                 WHERE nt.note_id=?1 ORDER BY t.name")?;
            detail.tags = stmt.query_map(params![note_id], |r| Ok(TagDto {
                id: r.get(0)?, name: r.get(1)?,
            }))?.collect::<Result<Vec<_>, _>>()?;
        }
        Ok(detail)
    }

    pub fn get_page(&self, note_id: String, page_index: i64) -> NoteResult<PageDto> {
        let conn = self.lock()?;
        Self::ensure_note(&conn, &note_id)?;
        conn.query_row(
            "SELECT id, note_id, page_index, body_text, strokes_json, updated_at \
             FROM pages WHERE note_id=?1 AND page_index=?2",
            params![note_id, page_index],
            |r| Ok(PageDto {
                id: r.get(0)?, note_id: r.get(1)?, page_index: r.get(2)?,
                body_text: r.get(3)?, strokes_json: r.get(4)?, updated_at: r.get(5)?,
            }),
        )
        .map_err(|e| match e {
            rusqlite::Error::QueryReturnedNoRows =>
                NoteError::NotFound { msg: format!("page {page_index} of {note_id}") },
            other => other.into(),
        })
    }

    pub fn save_page_text(
        &self,
        note_id: String,
        page_id: String,
        text: String,
    ) -> NoteResult<PageDto> {
        let current = {
            let conn = self.lock()?;
            Self::ensure_note(&conn, &note_id)?;
            Self::page_by_id(&conn, &note_id, &page_id)?
        };
        if current.body_text == text {
            return Ok(current);
        }
        if let Ok(mut stacks) = self.undo_stack.lock() {
            let stack = stacks.entry(note_id.clone()).or_default();
            stack.push((page_id.clone(), current.body_text.clone()));
            if stack.len() > 50 {
                stack.remove(0);
            }
        }
        if let Ok(mut stacks) = self.redo_stack.lock() {
            stacks.remove(&note_id);
        }
        let conn = self.lock()?;
        Self::apply_text(&conn, &note_id, &page_id, &text)
    }

    /// Persist freehand strokes (JSON) for a page without touching body_text.
    pub fn save_page_strokes(
        &self,
        note_id: String,
        page_id: String,
        strokes_json: String,
    ) -> NoteResult<PageDto> {
        let conn = self.lock()?;
        Self::ensure_note(&conn, &note_id)?;
        Self::page_by_id(&conn, &note_id, &page_id)?;
        let now = now_ms();
        conn.execute(
            "UPDATE pages SET strokes_json=?1, updated_at=?2 WHERE id=?3 AND note_id=?4",
            params![strokes_json, now, page_id, note_id],
        )?;
        conn.execute(
            "UPDATE notes SET updated_at=?1 WHERE id=?2",
            params![now, note_id],
        )?;
        Self::page_by_id(&conn, &note_id, &page_id)
    }

    pub fn add_page(&self, note_id: String) -> NoteResult<PageDto> {
        let conn = self.lock()?;
        Self::ensure_note(&conn, &note_id)?;
        let next: i64 = conn.query_row(
            "SELECT COALESCE(MAX(page_index), -1)+1 FROM pages WHERE note_id=?1",
            params![note_id], |r| r.get(0))?;
        let id = new_id();
        let now = now_ms();
        conn.execute(
            "INSERT INTO pages(id, note_id, page_index, body_text, updated_at)
             VALUES (?1, ?2, ?3, '', ?4)",
            params![id, note_id, next, now],
        )?;
        Self::refresh_page_count(&conn, &note_id)?;
        conn.execute(
            "UPDATE notes SET updated_at=?1 WHERE id=?2",
            params![now, note_id],
        )?;
        Self::page_by_id(&conn, &note_id, &id)
    }

    pub fn delete_page(&self, page_id: String) -> NoteResult<()> {
        let conn = self.lock()?;
        let (note_id, old_index): (String, i64) = conn.query_row(
            "SELECT note_id, page_index FROM pages WHERE id=?1",
            params![page_id],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .map_err(|_| NoteError::NotFound { msg: format!("page {page_id}") })?;
        let count: i64 = conn.query_row(
            "SELECT COUNT(*) FROM pages WHERE note_id=?1", params![note_id], |r| r.get(0))?;
        if count <= 1 {
            return Err(NoteError::Invalid { msg: "cannot delete the last page".into() });
        }
        conn.execute("DELETE FROM pages WHERE id=?1", params![page_id])?;
        let mut stmt = conn.prepare(
            "SELECT id FROM pages WHERE note_id=?1 ORDER BY page_index")?;
        let ids: Vec<String> = stmt.query_map(params![note_id], |r| r.get(0))?
            .collect::<Result<Vec<_>, _>>()?;
        drop(stmt);
        for (i, pid) in ids.iter().enumerate() {
            conn.execute(
                "UPDATE pages SET page_index=?1 WHERE id=?2",
                params![i as i64, pid],
            )?;
        }
        // Keep attachments of the deleted page visible: move them to the page
        // now occupying the same slot (or the last remaining page).
        if let Some(target) = ids.get((old_index.max(0) as usize).min(ids.len() - 1)) {
            conn.execute(
                "UPDATE attachments SET page_id=?1 WHERE page_id=?2",
                params![target, page_id],
            )?;
        }
        Self::refresh_page_count(&conn, &note_id)?;
        Self::rebuild_fts(&conn, &note_id)?;
        conn.execute(
            "UPDATE notes SET updated_at=?1 WHERE id=?2",
            params![now_ms(), note_id],
        )?;
        // Undo entries for a removed page would fail when restored later.
        if let Ok(mut stacks) = self.undo_stack.lock() {
            if let Some(stack) = stacks.get_mut(&note_id) {
                stack.retain(|(pid, _)| pid != &page_id);
            }
        }
        if let Ok(mut stacks) = self.redo_stack.lock() {
            if let Some(stack) = stacks.get_mut(&note_id) {
                stack.retain(|(pid, _)| pid != &page_id);
            }
        }
        Ok(())
    }

    pub fn reorder_pages(
        &self,
        note_id: String,
        ordered_page_ids: Vec<String>,
    ) -> NoteResult<()> {
        let conn = self.lock()?;
        Self::ensure_note(&conn, &note_id)?;
        let mut stmt = conn.prepare(
            "SELECT id FROM pages WHERE note_id=?1 ORDER BY page_index")?;
        let mut existing: Vec<String> = stmt.query_map(params![note_id], |r| r.get(0))?
            .collect::<Result<Vec<_>, _>>()?;
        drop(stmt);
        let mut incoming = ordered_page_ids.clone();
        existing.sort();
        incoming.sort();
        if existing != incoming {
            return Err(NoteError::Invalid {
                msg: "page ids do not match the note".into(),
            });
        }
        for (i, pid) in ordered_page_ids.iter().enumerate() {
            conn.execute(
                "UPDATE pages SET page_index=?1 WHERE id=?2 AND note_id=?3",
                params![i as i64, pid, note_id],
            )?;
        }
        conn.execute(
            "UPDATE notes SET updated_at=?1 WHERE id=?2",
            params![now_ms(), note_id],
        )?;
        Ok(())
    }

    /// Set a custom title. A non-empty title is protected from being
    /// overwritten by the auto-title (first line of page 0); an empty title
    /// clears the manual flag so auto-titling resumes.
    pub fn set_title(&self, note_id: String, title: String) -> NoteResult<()> {
        let conn = self.lock()?;
        Self::ensure_note(&conn, &note_id)?;
        let trimmed = title.trim();
        let manual = if trimmed.is_empty() { 0 } else { 1 };
        // Clearing the manual title immediately falls back to the first line
        // of page 0 instead of leaving an empty title until the next edit.
        let effective = if manual == 1 {
            trimmed.to_string()
        } else {
            Self::auto_title_for(&conn, &note_id)?
        };
        conn.execute(
            "UPDATE notes SET title=?1, title_manual=?2, updated_at=?3 WHERE id=?4",
            params![effective, manual, now_ms(), note_id],
        )?;
        Self::rebuild_fts(&conn, &note_id)?;
        Ok(())
    }

    pub fn set_starred(&self, note_id: String, starred: bool) -> NoteResult<()> {
        let conn = self.lock()?;
        Self::ensure_note(&conn, &note_id)?;
        conn.execute(
            "UPDATE notes SET is_starred=?1, updated_at=?2 WHERE id=?3",
            params![starred as i64, now_ms(), note_id],
        )?;
        Ok(())
    }

    pub fn set_template(&self, note_id: String, template: String) -> NoteResult<()> {
        if !matches!(template.as_str(), "blank" | "lined" | "grid" | "dotted") {
            return Err(NoteError::Invalid { msg: format!("unknown template: {template}") });
        }
        let conn = self.lock()?;
        Self::ensure_note(&conn, &note_id)?;
        conn.execute(
            "UPDATE notes SET template=?1, updated_at=?2 WHERE id=?3",
            params![template, now_ms(), note_id],
        )?;
        Ok(())
    }

    /// Persist note-level text formatting (font, size, alignment, bold).
    pub fn set_format(
        &self,
        note_id: String,
        font_size: i64,
        font_family: String,
        text_align: String,
        is_bold: bool,
    ) -> NoteResult<()> {
        if !(10..=48).contains(&font_size) {
            return Err(NoteError::Invalid { msg: "font size out of range".into() });
        }
        if !matches!(font_family.as_str(), "sans" | "serif" | "mono") {
            return Err(NoteError::Invalid { msg: format!("unknown font: {font_family}") });
        }
        if !matches!(text_align.as_str(), "start" | "center" | "end") {
            return Err(NoteError::Invalid { msg: format!("unknown align: {text_align}") });
        }
        let conn = self.lock()?;
        Self::ensure_note(&conn, &note_id)?;
        conn.execute(
            "UPDATE notes SET font_size=?1, font_family=?2, text_align=?3, is_bold=?4, \
             updated_at=?5 WHERE id=?6",
            params![font_size, font_family, text_align, is_bold as i64, now_ms(), note_id],
        )?;
        Ok(())
    }

    pub fn move_to_folder(
        &self,
        note_id: String,
        folder_id: Option<String>,
    ) -> NoteResult<()> {
        let conn = self.lock()?;
        Self::ensure_note(&conn, &note_id)?;
        conn.execute(
            "UPDATE notes SET folder_id=?1, updated_at=?2 WHERE id=?3",
            params![folder_id, now_ms(), note_id],
        )?;
        Ok(())
    }

    pub fn soft_delete(&self, note_id: String) -> NoteResult<()> {
        let conn = self.lock()?;
        Self::ensure_note(&conn, &note_id)?;
        conn.execute(
            "UPDATE notes SET is_deleted=1, updated_at=?1 WHERE id=?2",
            params![now_ms(), note_id],
        )?;
        conn.execute("DELETE FROM notes_fts WHERE note_id=?1", params![note_id])?;
        Ok(())
    }

    /// Notes in the trash (soft-deleted), newest first.
    pub fn list_trash(&self) -> NoteResult<Vec<NoteSummary>> {
        let conn = self.lock()?;
        let mut stmt = conn.prepare(
            "SELECT notes.id, notes.title, notes.folder_id, notes.is_starred, \
                    notes.page_count, notes.created_at, notes.updated_at, \
                    (SELECT p.id FROM pages p WHERE p.note_id=notes.id ORDER BY p.page_index LIMIT 1), \
                    (SELECT substr(p.body_text, 1, 240) FROM pages p WHERE p.note_id=notes.id ORDER BY p.page_index LIMIT 1) \
             FROM notes WHERE notes.is_deleted=1 \
             ORDER BY notes.updated_at DESC, notes.id DESC",
        )?;
        let rows = stmt
            .query_map([], |r| {
                Ok(NoteSummary {
                    id: r.get(0)?,
                    title: r.get(1)?,
                    folder_id: r.get(2)?,
                    is_starred: r.get::<_, i64>(3)? != 0,
                    page_count: r.get(4)?,
                    created_at: r.get(5)?,
                    updated_at: r.get(6)?,
                    thumb_page_id: r.get(7)?,
                    preview_text: r.get::<_, Option<String>>(8)?.unwrap_or_default(),
                })
            })?
            .collect::<Result<Vec<_>, _>>()?;
        Ok(rows)
    }

    /// Restore a note from the trash and re-index it for search.
    pub fn restore_note(&self, note_id: String) -> NoteResult<()> {
        let conn = self.lock()?;
        let changed = conn.execute(
            "UPDATE notes SET is_deleted=0, updated_at=?1 WHERE id=?2 AND is_deleted=1",
            params![now_ms(), note_id],
        )?;
        if changed == 0 {
            return Err(NoteError::NotFound { msg: format!("trash note {note_id}") });
        }
        Self::rebuild_fts(&conn, &note_id)?;
        Ok(())
    }

    /// Permanently delete a note, its rows and its media files.
    pub fn purge_note(&self, note_id: String) -> NoteResult<()> {
        let files: Vec<String> = {
            let conn = self.lock()?;
            let mut stmt = conn.prepare(
                "SELECT rel_path FROM attachments WHERE note_id=?1")?;
            let rows = stmt
                .query_map(params![note_id], |r| r.get::<_, String>(0))?
                .collect::<Result<Vec<_>, _>>()?;
            conn.execute("DELETE FROM notes_fts WHERE note_id=?1", params![note_id])?;
            conn.execute("DELETE FROM notes WHERE id=?1", params![note_id])?;
            rows
        };
        for rel in files {
            let path = self.media_dir.join(&rel);
            if path.is_file() {
                let _ = std::fs::remove_file(path);
            }
        }
        if let Ok(mut stacks) = self.undo_stack.lock() {
            stacks.remove(&note_id);
        }
        if let Ok(mut stacks) = self.redo_stack.lock() {
            stacks.remove(&note_id);
        }
        Ok(())
    }

    pub fn create_folder(
        &self,
        name: String,
        parent_id: Option<String>,
    ) -> NoteResult<String> {
        let trimmed = name.trim();
        if trimmed.is_empty() {
            return Err(NoteError::Invalid { msg: "folder name is empty".into() });
        }
        let conn = self.lock()?;
        let id = new_id();
        let now = now_ms();
        conn.execute(
            "INSERT INTO folders(id, parent_id, name, created_at, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?4)",
            params![id, parent_id, trimmed, now],
        )?;
        Ok(id)
    }

    pub fn list_folders(&self) -> NoteResult<Vec<FolderDto>> {
        let conn = self.lock()?;
        let mut stmt = conn.prepare(
            "SELECT id, parent_id, name, sort_order, created_at, updated_at \
             FROM folders ORDER BY sort_order, name")?;
        let rows = stmt.query_map([], |r| Ok(FolderDto {
            id: r.get(0)?, parent_id: r.get(1)?, name: r.get(2)?,
            sort_order: r.get(3)?, created_at: r.get(4)?, updated_at: r.get(5)?,
        }))?.collect::<Result<Vec<_>, _>>()?;
        Ok(rows)
    }

    pub fn create_tag(&self, name: String) -> NoteResult<String> {
        let trimmed = name.trim().to_lowercase();
        if trimmed.is_empty() {
            return Err(NoteError::Invalid { msg: "tag name is empty".into() });
        }
        let conn = self.lock()?;
        conn.execute(
            "INSERT OR IGNORE INTO tags(id, name) VALUES (?1, ?2)",
            params![new_id(), trimmed],
        )?;
        let id: String = conn.query_row(
            "SELECT id FROM tags WHERE name=?1", params![trimmed], |r| r.get(0))?;
        Ok(id)
    }

    pub fn list_tags(&self) -> NoteResult<Vec<TagDto>> {
        let conn = self.lock()?;
        let mut stmt = conn.prepare("SELECT id, name FROM tags ORDER BY name")?;
        let rows = stmt.query_map([], |r| Ok(TagDto { id: r.get(0)?, name: r.get(1)? }))?
            .collect::<Result<Vec<_>, _>>()?;
        Ok(rows)
    }

    pub fn set_tags(&self, note_id: String, tag_ids: Vec<String>) -> NoteResult<()> {
        let conn = self.lock()?;
        Self::ensure_note(&conn, &note_id)?;
        conn.execute("DELETE FROM note_tags WHERE note_id=?1", params![note_id])?;
        for tid in &tag_ids {
            conn.execute(
                "INSERT OR IGNORE INTO note_tags(note_id, tag_id) VALUES (?1, ?2)",
                params![note_id, tid],
            )?;
        }
        conn.execute(
            "UPDATE notes SET updated_at=?1 WHERE id=?2",
            params![now_ms(), note_id],
        )?;
        Ok(())
    }

    pub fn search_notes(
        &self,
        query: String,
        limit: i64,
        offset: i64,
    ) -> NoteResult<Vec<NoteSummary>> {
        let expr = Self::sanitize_fts_query(&query);
        if expr.is_empty() {
            return Ok(Vec::new());
        }
        let conn = self.lock()?;
        let mut stmt = conn.prepare(
            "SELECT n.id, n.title, n.folder_id, n.is_starred, n.page_count, \
                    n.created_at, n.updated_at, \
                    (SELECT p.id FROM pages p WHERE p.note_id=n.id ORDER BY p.page_index LIMIT 1), \
                    (SELECT substr(p.body_text, 1, 240) FROM pages p WHERE p.note_id=n.id ORDER BY p.page_index LIMIT 1) \
             FROM notes_fts f JOIN notes n ON n.id=f.note_id \
             WHERE notes_fts MATCH ?1 AND n.is_deleted=0 \
             ORDER BY n.updated_at DESC LIMIT ?2 OFFSET ?3",
        )?;
        let rows = stmt.query_map(
            params![expr, limit.max(1), offset.max(0)],
            |r| Ok(NoteSummary {
                id: r.get(0)?, title: r.get(1)?, folder_id: r.get(2)?,
                is_starred: r.get::<_, i64>(3)? != 0, page_count: r.get(4)?,
                created_at: r.get(5)?, updated_at: r.get(6)?, thumb_page_id: r.get(7)?,
                preview_text: r.get::<_, Option<String>>(8)?.unwrap_or_default(),
            }),
        )?.collect::<Result<Vec<_>, _>>()?;
        Ok(rows)
    }

    pub fn add_attachment(
        &self,
        note_id: String,
        page_id: Option<String>,
        kind: String,
        rel_path: String,
        mime: String,
        size_bytes: i64,
        width: i64,
        height: i64,
        duration_ms: Option<i64>,
    ) -> NoteResult<String> {
        let conn = self.lock()?;
        Self::ensure_note(&conn, &note_id)?;
        // Attachments always belong to a page so the editor can show them:
        // missing/invalid page ids fall back to the first page.
        let page_id = match page_id {
            Some(pid) => {
                let ok: bool = conn.query_row(
                    "SELECT EXISTS(SELECT 1 FROM pages WHERE id=?1 AND note_id=?2)",
                    params![pid, note_id],
                    |r| r.get(0),
                )?;
                if ok { Some(pid) } else { Self::first_page_id(&conn, &note_id) }
            }
            None => Self::first_page_id(&conn, &note_id),
        };
        let id = new_id();
        conn.execute(
            "INSERT INTO attachments(id, note_id, page_id, kind, rel_path, mime, \
             size_bytes, width, height, duration_ms) \
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)",
            params![id, note_id, page_id, kind, rel_path, mime, size_bytes, width, height, duration_ms],
        )?;
        conn.execute(
            "UPDATE notes SET updated_at=?1 WHERE id=?2",
            params![now_ms(), note_id],
        )?;
        Ok(id)
    }

    pub fn undo(&self, note_id: String) -> NoteResult<Option<PageDto>> {
        let entry = {
            let mut stacks = self.undo_stack.lock().map_err(|_| NoteError::Db {
                msg: "undo mutex poisoned".into(),
            })?;
            stacks.get_mut(&note_id).and_then(|s| s.pop())
        };
        let Some((page_id, previous_text)) = entry else { return Ok(None) };
        let conn = self.lock()?;
        let current = Self::page_by_id(&conn, &note_id, &page_id)?;
        if let Ok(mut stacks) = self.redo_stack.lock() {
            stacks.entry(note_id.clone()).or_default()
                .push((page_id.clone(), current.body_text.clone()));
        }
        Self::apply_text(&conn, &note_id, &page_id, &previous_text).map(Some)
    }

    pub fn redo(&self, note_id: String) -> NoteResult<Option<PageDto>> {
        let entry = {
            let mut stacks = self.redo_stack.lock().map_err(|_| NoteError::Db {
                msg: "redo mutex poisoned".into(),
            })?;
            stacks.get_mut(&note_id).and_then(|s| s.pop())
        };
        let Some((page_id, next_text)) = entry else { return Ok(None) };
        let conn = self.lock()?;
        let current = Self::page_by_id(&conn, &note_id, &page_id)?;
        if let Ok(mut stacks) = self.undo_stack.lock() {
            let stack = stacks.entry(note_id.clone()).or_default();
            stack.push((page_id.clone(), current.body_text.clone()));
            if stack.len() > 50 {
                stack.remove(0);
            }
        }
        Self::apply_text(&conn, &note_id, &page_id, &next_text).map(Some)
    }

    /// Export one note as a `.mnote` ZIP: manifest.json + note.json + media files.
    /// Written as a stream so large media never sits in RAM at once.
    pub fn export_mnote(&self, note_id: String, dest_path: String) -> NoteResult<()> {
        let detail = self.get_note(note_id.clone())?;
        let mut page_index_of: HashMap<String, i64> = HashMap::new();
        for p in &detail.pages {
            page_index_of.insert(p.id.clone(), p.page_index);
        }
        let package = PackageNote {
            title: detail.title.clone(),
            is_starred: detail.is_starred,
            template: detail.template.clone(),
            font_size: detail.font_size,
            font_family: detail.font_family.clone(),
            text_align: detail.text_align.clone(),
            is_bold: detail.is_bold,
            tags: detail.tags.iter().map(|t| t.name.clone()).collect(),
            pages: detail.pages.iter().map(|p| PackagePage {
                body_text: p.body_text.clone(),
                strokes_json: p.strokes_json.clone(),
            }).collect(),
            attachments: detail.attachments.iter().map(|a| PackageAttachment {
                kind: a.kind.clone(),
                rel_path: a.rel_path.clone(),
                mime: a.mime.clone(),
                size_bytes: a.size_bytes,
                width: a.width,
                height: a.height,
                duration_ms: a.duration_ms,
                page_index: a.page_id.as_ref().and_then(|pid| page_index_of.get(pid).copied()),
            }).collect(),
        };

        let file = std::fs::File::create(&dest_path)?;
        let mut zip = zip::ZipWriter::new(file);
        let options = zip::write::SimpleFileOptions::default()
            .compression_method(zip::CompressionMethod::Deflated);

        let manifest = serde_json::json!({
            "format": "malnote",
            "version": 1,
            "note_id": note_id,
            "exported_at": now_ms(),
        });
        zip.start_file("manifest.json", options)?;
        zip.write_all(serde_json::to_string(&manifest)?.as_bytes())?;

        zip.start_file("note.json", options)?;
        zip.write_all(serde_json::to_string(&package)?.as_bytes())?;

        for att in &detail.attachments {
            let src = self.media_dir.join(&att.rel_path);
            if !src.is_file() {
                continue;
            }
            let entry_name = format!(
                "media/{}",
                Path::new(&att.rel_path)
                    .file_name()
                    .map(|n| n.to_string_lossy().into_owned())
                    .unwrap_or_else(|| fallback_name(att))
            );
            zip.start_file(entry_name, options)?;
            let mut f = std::fs::File::open(&src)?;
            std::io::copy(&mut f, &mut zip)?;
        }
        zip.finish().map_err(|e| NoteError::Package { msg: e.to_string() })?;
        Ok(())
    }

    pub fn import_mnote(&self, src_path: String) -> NoteResult<String> {
        let file = std::fs::File::open(&src_path)?;
        let mut archive = zip::ZipArchive::new(file)
            .map_err(|e| NoteError::Package { msg: e.to_string() })?;

        let json = {
            let mut entry = archive.by_name("note.json").map_err(|e| NoteError::Package {
                msg: format!("note.json missing: {e}"),
            })?;
            let mut s = String::new();
            entry.read_to_string(&mut s)?;
            s
        };
        let package: PackageNote = serde_json::from_str(&json)?;

        let note_id = new_id();
        let now = now_ms();
        let font_size = if (10..=48).contains(&package.font_size) { package.font_size } else { 17 };
        let font_family = match package.font_family.as_str() {
            "serif" | "mono" | "sans" => package.font_family.clone(),
            _ => "sans".to_string(),
        };
        let text_align = match package.text_align.as_str() {
            "center" | "end" | "start" => package.text_align.clone(),
            _ => "start".to_string(),
        };
        let template = match package.template.as_str() {
            "lined" | "grid" | "dotted" | "blank" => package.template.clone(),
            _ => "blank".to_string(),
        };
        let mut page_ids: Vec<String> = Vec::new();
        // Resolve tags before taking the DB lock (create_tag locks it too).
        let tag_ids: Vec<String> = package
            .tags
            .iter()
            .filter_map(|t| self.create_tag(t.clone()).ok())
            .collect();
        {
            let conn = self.lock()?;
            // An imported note with a title keeps it as a manual title so
            // editing page 0 does not overwrite it with the first line.
            let manual = if package.title.trim().is_empty() { 0 } else { 1 };
            conn.execute(
                "INSERT INTO notes(id, title, title_manual, is_starred, template, \
                 font_size, font_family, text_align, is_bold, created_at, updated_at) \
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?10)",
                params![note_id, package.title, manual, package.is_starred as i64, template,
                        font_size, font_family, text_align, package.is_bold as i64, now],
            )?;
            for (i, page) in package.pages.iter().enumerate() {
                let pid = new_id();
                conn.execute(
                    "INSERT INTO pages(id, note_id, page_index, body_text, strokes_json, updated_at)
                     VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
                    params![pid, note_id, i as i64, page.body_text, page.strokes_json, now],
                )?;
                page_ids.push(pid);
            }
            // A note must always have at least one page to be editable.
            if page_ids.is_empty() {
                let pid = new_id();
                conn.execute(
                    "INSERT INTO pages(id, note_id, page_index, body_text, updated_at)
                     VALUES (?1, ?2, 0, '', ?3)",
                    params![pid, note_id, now],
                )?;
                page_ids.push(pid);
            }
            for tag_id in &tag_ids {
                let _ = conn.execute(
                    "INSERT OR IGNORE INTO note_tags(note_id, tag_id) VALUES (?1, ?2)",
                    params![note_id, tag_id],
                );
            }
            Self::refresh_page_count(&conn, &note_id)?;
        }

        for att in &package.attachments {
            let src_name = Path::new(&att.rel_path)
                .file_name()
                .map(|n| n.to_string_lossy().into_owned())
                .unwrap_or_else(|| new_id());
            let entry_name = format!("media/{src_name}");
            let Ok(mut entry) = archive.by_name(&entry_name) else {
                continue;
            };
            // Give imported media a fresh unique name so importing the same
            // package twice can never overwrite another note's file.
            let ext = Path::new(&src_name)
                .extension()
                .map(|e| format!(".{}", e.to_string_lossy()))
                .unwrap_or_default();
            let rel_path = format!("{}{}", new_id(), ext);
            let dest = self.media_dir.join(&rel_path);
            let Ok(mut out) = std::fs::File::create(&dest) else {
                continue;
            };
            if std::io::copy(&mut entry, &mut out).is_err() {
                let _ = std::fs::remove_file(&dest);
                continue;
            }
            drop(out);
            let page_id = att
                .page_index
                .and_then(|idx| {
                    if idx >= 0 && (idx as usize) < page_ids.len() {
                        Some(page_ids[idx as usize].clone())
                    } else {
                        None
                    }
                })
                .or_else(|| page_ids.first().cloned());
            let conn = self.lock()?;
            conn.execute(
                "INSERT INTO attachments(id, note_id, page_id, kind, rel_path, mime, \
                 size_bytes, width, height, duration_ms) \
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)",
                params![new_id(), note_id, page_id, att.kind, rel_path, att.mime,
                        att.size_bytes, att.width, att.height, att.duration_ms],
            )?;
        }
        let conn = self.lock()?;
        Self::rebuild_fts(&conn, &note_id)?;
        Ok(note_id)
    }

    /// Word export: minimal valid .docx (ZIP of XML parts), written as a
    /// stream. Each note page becomes a page break in Word; handwriting
    /// strokes are listed as an attachment note (they have no Word equivalent).
    pub fn export_docx(&self, note_id: String, dest_path: String) -> NoteResult<()> {
        let detail = self.get_note(note_id)?;
        let file = std::fs::File::create(&dest_path)?;
        let mut zip = zip::ZipWriter::new(file);
        let options = zip::write::SimpleFileOptions::default()
            .compression_method(zip::CompressionMethod::Deflated);

        zip.start_file("[Content_Types].xml", options)?;
        zip.write_all(concat!(
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>",
            "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">",
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>",
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/>",
            "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>",
            "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>",
            "</Types>"
        ).as_bytes())?;

        zip.start_file("_rels/.rels", options)?;
        zip.write_all(concat!(
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>",
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">",
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>",
            "</Relationships>"
        ).as_bytes())?;

        zip.start_file("word/_rels/document.xml.rels", options)?;
        zip.write_all(concat!(
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>",
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">",
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>",
            "</Relationships>"
        ).as_bytes())?;

        zip.start_file("word/styles.xml", options)?;
        zip.write_all(concat!(
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>",
            "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">",
            "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\">",
            "<w:name w:val=\"Normal\"/></w:style>",
            "<w:style w:type=\"paragraph\" w:styleId=\"Title\">",
            "<w:name w:val=\"Title\"/><w:basedOn w:val=\"Normal\"/>",
            "<w:rPr><w:b/><w:sz w:val=\"36\"/></w:rPr></w:style>",
            "</w:styles>"
        ).as_bytes())?;

        let mut doc = String::new();
        doc.push_str(concat!(
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>",
            "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">",
            "<w:body>"
        ));
        if !detail.title.is_empty() {
            doc.push_str(&format!(
                "<w:p><w:pPr><w:pStyle w:val=\"Title\"/></w:pPr><w:r><w:t xml:space=\"preserve\">{}</w:t></w:r></w:p>",
                xml_escape(&detail.title)
            ));
        }
        for (pi, page) in detail.pages.iter().enumerate() {
            if pi > 0 {
                doc.push_str("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>");
            }
            for line in page.body_text.lines() {
                if line.is_empty() {
                    doc.push_str("<w:p/>");
                } else {
                    doc.push_str(&format!(
                        "<w:p><w:r><w:t xml:space=\"preserve\">{}</w:t></w:r></w:p>",
                        xml_escape(line)
                    ));
                }
            }
            if page.strokes_json.as_deref().map(|s| s.len() > 2).unwrap_or(false) {
                doc.push_str("<w:p><w:r><w:t xml:space=\"preserve\">[Hình vẽ tay kèm theo trong MalNote]</w:t></w:r></w:p>");
            }
        }
        if !detail.attachments.is_empty() {
            doc.push_str("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>");
            doc.push_str("<w:p><w:pPr><w:pStyle w:val=\"Title\"/></w:pPr><w:r><w:t>Dinh kem</w:t></w:r></w:p>");
            for att in &detail.attachments {
                doc.push_str(&format!(
                    "<w:p><w:r><w:t xml:space=\"preserve\">- {} ({}, {} bytes)</w:t></w:r></w:p>",
                    xml_escape(&att.rel_path),
                    xml_escape(&att.kind),
                    att.size_bytes
                ));
            }
        }
        doc.push_str("<w:sectPr/></w:body></w:document>");

        zip.start_file("word/document.xml", options)?;
        zip.write_all(doc.as_bytes())?;
        zip.finish().map_err(|e| NoteError::Package { msg: e.to_string() })?;
        Ok(())
    }

    /// Plain-text export, streamed page by page.
    pub fn export_text(&self, note_id: String, dest_path: String) -> NoteResult<()> {
        let detail = self.get_note(note_id)?;
        let mut out = std::fs::File::create(&dest_path)?;
        writeln!(out, "# {}", detail.title)?;
        for page in &detail.pages {
            writeln!(out, "\n--- Page {} ---\n", page.page_index + 1)?;
            write!(out, "{}", page.body_text)?;
        }
        Ok(())
    }
}

fn xml_escape(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for c in s.chars() {
        match c {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            '\'' => out.push_str("&apos;"),
            _ => out.push(c),
        }
    }
    out
}

fn fallback_name(att: &AttachmentDto) -> String {
    att.id.clone()
}

// ---------------------------------------------------------------------------
// Tests (run by GitHub Actions via `cargo test` — never locally, see AGENTS.md)
// ---------------------------------------------------------------------------

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_core() -> (Arc<NoteCore>, PathBuf) {
        let dir = std::env::temp_dir().join(format!("malnote-test-{}", new_id()));
        std::fs::create_dir_all(&dir).unwrap();
        let core = NoteCore::new(
            dir.join("test.db").to_string_lossy().into_owned(),
            dir.join("media").to_string_lossy().into_owned(),
        )
        .unwrap();
        (core, dir)
    }

    #[test]
    fn crud_search_undo_and_package_roundtrip() {
        let (core, dir) = temp_core();
        // Empty initial title: the first non-empty line of page 0 auto-titles it.
        let note_id = core.create_note(None, "".into()).unwrap();

        let detail = core.get_note(note_id.clone()).unwrap();
        assert_eq!(detail.pages.len(), 1);
        let page_id = detail.pages[0].id.clone();

        core.save_page_text(note_id.clone(), page_id.clone(), "160896\nhello world".into())
            .unwrap();

        let list = core
            .list_notes(None, Some("hello".into()), None,
                        SortField::UpdatedAt, SortDirection::Desc, None, None, 10)
            .unwrap();
        assert_eq!(list.total, 1);
        assert_eq!(list.items[0].title, "160896");

        let found = core.search_notes("hello".into(), 10, 0).unwrap();
        assert_eq!(found.len(), 1);

        // Undo restores the empty page, redo brings the text back.
        let undone = core.undo(note_id.clone()).unwrap().unwrap();
        assert_eq!(undone.body_text, "");
        let redone = core.redo(note_id.clone()).unwrap().unwrap();
        assert!(redone.body_text.contains("hello world"));

        // Pagination / pages
        let page2 = core.add_page(note_id.clone()).unwrap();
        assert_eq!(page2.page_index, 1);
        core.reorder_pages(note_id.clone(), vec![page2.id.clone(), page_id.clone()])
            .unwrap();
        core.delete_page(page2.id.clone()).unwrap();

        // .mnote export -> import roundtrip
        let pkg_path = dir.join("out.mnote");
        core.export_mnote(note_id.clone(), pkg_path.to_string_lossy().into_owned())
            .unwrap();
        let imported_id = core
            .import_mnote(pkg_path.to_string_lossy().into_owned())
            .unwrap();
        assert_ne!(imported_id, note_id);
        let imported = core.get_note(imported_id).unwrap();
        assert_eq!(imported.title, "160896");
        assert!(imported.pages[0].body_text.contains("hello world"));

        // Word (.docx) export: ZIP with word/document.xml containing the text.
        let docx_path = dir.join("out.docx");
        core.export_docx(note_id.clone(), docx_path.to_string_lossy().into_owned())
            .unwrap();
        {
            let f = std::fs::File::open(&docx_path).unwrap();
            let mut archive = zip::ZipArchive::new(f).unwrap();
            let mut doc = String::new();
            archive.by_name("word/document.xml").unwrap().read_to_string(&mut doc).unwrap();
            assert!(doc.contains("hello world"), "docx body missing text: {doc}");
            assert!(archive.by_name("[Content_Types].xml").is_ok());
        }

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn manual_title_survives_edits_and_trash_restores() {
        let (core, dir) = temp_core();
        let note_id = core.create_note(None, "".into()).unwrap();
        let page_id = core.get_note(note_id.clone()).unwrap().pages[0].id.clone();
        core.save_page_text(note_id.clone(), page_id.clone(), "dong dau".into())
            .unwrap();
        assert_eq!(core.get_note(note_id.clone()).unwrap().title, "dong dau");

        // Manual rename is protected from auto-title.
        core.set_title(note_id.clone(), "  Tên tôi đặt  ".into()).unwrap();
        assert_eq!(core.get_note(note_id.clone()).unwrap().title, "Tên tôi đặt");
        core.save_page_text(note_id.clone(), page_id.clone(), "dong khac".into())
            .unwrap();
        assert_eq!(core.get_note(note_id.clone()).unwrap().title, "Tên tôi đặt");
        let found = core.search_notes("Tên tôi".into(), 10, 0).unwrap();
        assert_eq!(found.len(), 1);

        // Clearing the title re-enables auto-titling.
        core.set_title(note_id.clone(), "   ".into()).unwrap();
        core.save_page_text(note_id.clone(), page_id.clone(), "tu dong lai".into())
            .unwrap();
        assert_eq!(core.get_note(note_id.clone()).unwrap().title, "tu dong lai");

        // Trash: soft delete -> list_trash -> restore -> gone from trash.
        core.set_title(note_id.clone(), "Ghi chu rac".into()).unwrap();
        core.soft_delete(note_id.clone()).unwrap();
        assert_eq!(core.list_notes(None, None, None, SortField::UpdatedAt,
            SortDirection::Desc, None, None, 10).unwrap().total, 0);
        let trash = core.list_trash().unwrap();
        assert_eq!(trash.len(), 1);
        assert_eq!(trash[0].title, "Ghi chu rac");
        core.restore_note(note_id.clone()).unwrap();
        assert!(core.list_trash().unwrap().is_empty());
        assert_eq!(core.count_notes(None).unwrap(), 1);
        assert_eq!(core.search_notes("Ghi chu".into(), 10, 0).unwrap().len(), 1);

        // Permanent purge removes the note and its attachment file.
        let media = dir.join("media");
        let file_name = "purge-me.bin";
        std::fs::write(media.join(file_name), b"abc").unwrap();
        core.add_attachment(note_id.clone(), Some(page_id.clone()), "PDF".into(),
            file_name.into(), "application/pdf".into(), 3, 0, 0, None).unwrap();
        core.soft_delete(note_id.clone()).unwrap();
        core.purge_note(note_id.clone()).unwrap();
        assert!(core.list_trash().unwrap().is_empty());
        assert!(!media.join(file_name).exists());
        assert!(core.get_note(note_id).is_err());

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn punctuation_query_returns_empty_and_import_keeps_title() {
        let (core, dir) = temp_core();
        let note_id = core.create_note(None, "".into()).unwrap();
        let page_id = core.get_note(note_id.clone()).unwrap().pages[0].id.clone();
        core.save_page_text(note_id.clone(), page_id, "noi dung".into()).unwrap();

        // A query made only of punctuation must not error out FTS5.
        let list = core
            .list_notes(None, Some("!!! ???".into()), None,
                        SortField::UpdatedAt, SortDirection::Desc, None, None, 10)
            .unwrap();
        assert_eq!(list.total, 0);
        assert!(list.items.is_empty());

        // An imported note with a title keeps that title after page 0 is edited.
        core.set_title(note_id.clone(), "Tieu de goc".into()).unwrap();
        let pkg = dir.join("pkg.mnote");
        core.export_mnote(note_id.clone(), pkg.to_string_lossy().into_owned()).unwrap();
        let imported_id = core.import_mnote(pkg.to_string_lossy().into_owned()).unwrap();
        let imported = core.get_note(imported_id.clone()).unwrap();
        assert_eq!(imported.title, "Tieu de goc");
        core.save_page_text(imported_id.clone(), imported.pages[0].id.clone(), "dong moi".into())
            .unwrap();
        assert_eq!(core.get_note(imported_id).unwrap().title, "Tieu de goc");

        // Quote-only queries and unbalanced quotes must not error out FTS5.
        let quote_only = core
            .list_notes(None, Some("\"\" \"\"".into()), None,
                        SortField::UpdatedAt, SortDirection::Desc, None, None, 10)
            .unwrap();
        assert_eq!(quote_only.total, 0);
        let quoted = core
            .list_notes(None, Some("\"dong\"".into()), None,
                        SortField::UpdatedAt, SortDirection::Desc, None, None, 10)
            .unwrap();
        assert!(quoted.total >= 1);

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn format_paging_and_attachment_maintenance() {
        let (core, dir) = temp_core();
        let note_id = core.create_note(None, "".into()).unwrap();
        let detail = core.get_note(note_id.clone()).unwrap();
        assert_eq!(detail.font_size, 17);
        assert_eq!(detail.font_family, "sans");
        assert_eq!(detail.text_align, "start");
        assert!(!detail.is_bold);

        // Format persists and invalid values are rejected.
        core.set_format(note_id.clone(), 24, "serif".into(), "center".into(), true)
            .unwrap();
        let detail = core.get_note(note_id.clone()).unwrap();
        assert_eq!(detail.font_size, 24);
        assert_eq!(detail.font_family, "serif");
        assert_eq!(detail.text_align, "center");
        assert!(detail.is_bold);
        assert!(core.set_format(note_id.clone(), 99, "sans".into(), "start".into(), false).is_err());
        assert!(core.set_format(note_id.clone(), 17, "comic".into(), "start".into(), false).is_err());

        // Emptying page 0 clears the auto title; clearing a manual title
        // immediately falls back to the first line of page 0.
        let page0 = detail.pages[0].id.clone();
        core.save_page_text(note_id.clone(), page0.clone(), "dong dau".into()).unwrap();
        assert_eq!(core.get_note(note_id.clone()).unwrap().title, "dong dau");
        core.save_page_text(note_id.clone(), page0.clone(), "".into()).unwrap();
        assert_eq!(core.get_note(note_id.clone()).unwrap().title, "");
        core.save_page_text(note_id.clone(), page0.clone(), "dong khac".into()).unwrap();
        core.set_title(note_id.clone(), "Ten rieng".into()).unwrap();
        core.set_title(note_id.clone(), "  ".into()).unwrap();
        assert_eq!(core.get_note(note_id.clone()).unwrap().title, "dong khac");

        // Attachments without a page fall back to page 0; deleting a page moves
        // its attachments to a remaining page instead of orphaning them.
        let media = dir.join("media");
        std::fs::write(media.join("no-page.bin"), b"x").unwrap();
        let att1 = core.add_attachment(
            note_id.clone(), None, "PDF".into(), "no-page.bin".into(),
            "application/pdf".into(), 1, 0, 0, None,
        ).unwrap();
        let d = core.get_note(note_id.clone()).unwrap();
        assert_eq!(
            d.attachments.iter().find(|a| a.id == att1).unwrap().page_id.as_deref(),
            Some(page0.as_str())
        );
        let page1 = core.add_page(note_id.clone()).unwrap();
        core.save_page_text(note_id.clone(), page1.id.clone(), "tam".into()).unwrap();
        let att3 = core.add_attachment(
            note_id.clone(), Some(page1.id.clone()), "PDF".into(), "p1.bin".into(),
            "application/pdf".into(), 1, 0, 0, None,
        ).unwrap();
        core.delete_page(page1.id.clone()).unwrap();
        let d = core.get_note(note_id.clone()).unwrap();
        assert_eq!(d.pages.len(), 1);
        assert_eq!(
            d.attachments.iter().find(|a| a.id == att3).unwrap().page_id.as_deref(),
            Some(page0.as_str())
        );
        // Deleting a page drops its undo entries, so undo applies the previous
        // page0 entry instead of failing on the removed page.
        let undone = core.undo(note_id.clone()).unwrap().unwrap();
        assert_eq!(undone.id, page0);
        core.save_page_text(note_id.clone(), page0.clone(), "dong khac".into()).unwrap();

        // FTS queries containing quotes or punctuation never error.
        let quoted = core
            .list_notes(None, Some("dong \"khac".into()), None,
                        SortField::UpdatedAt, SortDirection::Desc, None, None, 10)
            .unwrap();
        assert_eq!(quoted.total, 1);
        core.save_page_text(note_id.clone(), page0.clone(), "noi dung co dau ngoac".into())
            .unwrap();
        let found = core
            .list_notes(None, Some("noi".into()), None,
                        SortField::UpdatedAt, SortDirection::Desc, None, None, 10)
            .unwrap();
        assert_eq!(found.total, 1);
        let unbalanced = core
            .list_notes(None, Some("\"noi".into()), None,
                        SortField::UpdatedAt, SortDirection::Desc, None, None, 10)
            .unwrap();
        assert_eq!(unbalanced.total, 1);

        // list_notes pagination reports has_more for remaining rows, not total.
        for i in 0..3 {
            core.create_note(None, format!("nota {i}")).unwrap();
        }
        let first = core
            .list_notes(None, None, None, SortField::CreatedAt, SortDirection::Desc,
                        None, None, 2)
            .unwrap();
        assert_eq!(first.items.len(), 2);
        assert_eq!(first.total, 4);
        assert!(first.has_more);
        let last_item = first.items.last().unwrap();
        let second = core
            .list_notes(None, None, None, SortField::CreatedAt, SortDirection::Desc,
                        Some(last_item.created_at.to_string()), Some(last_item.id.clone()), 2)
            .unwrap();
        assert_eq!(second.items.len(), 2);
        assert!(!second.has_more);

        // Format survives an .mnote roundtrip.
        let fmt_pkg = dir.join("fmt.mnote");
        core.export_mnote(note_id.clone(), fmt_pkg.to_string_lossy().into_owned()).unwrap();
        let fmt_imported = core.import_mnote(fmt_pkg.to_string_lossy().into_owned()).unwrap();
        let idet = core.get_note(fmt_imported).unwrap();
        assert_eq!(idet.font_size, 24);
        assert_eq!(idet.font_family, "serif");
        assert_eq!(idet.text_align, "center");
        assert!(idet.is_bold);

        // Legacy v1 package (no format fields, no pages, attachment w/o page):
        // imports with defaults, gets one editable page, media is copied and
        // the attachment is attached to that page.
        let legacy = dir.join("legacy.mnote");
        {
            let f = std::fs::File::create(&legacy).unwrap();
            let mut z = zip::ZipWriter::new(f);
            let opts = zip::write::SimpleFileOptions::default();
            z.start_file("note.json", opts).unwrap();
            z.write_all(
                br#"{"title":"Legacy","is_starred":false,"template":"lined","tags":[],"pages":[],"attachments":[{"kind":"PDF","rel_path":"doc.pdf","mime":"application/pdf","size_bytes":3,"width":0,"height":0,"duration_ms":null,"page_index":null}]}"#,
            ).unwrap();
            z.start_file("media/doc.pdf", opts).unwrap();
            z.write_all(b"pdf").unwrap();
            z.finish().unwrap();
        }
        let legacy_id = core.import_mnote(legacy.to_string_lossy().into_owned()).unwrap();
        let legacy_detail = core.get_note(legacy_id).unwrap();
        assert_eq!(legacy_detail.title, "Legacy");
        assert_eq!(legacy_detail.pages.len(), 1);
        assert_eq!(legacy_detail.font_size, 17);
        assert_eq!(legacy_detail.font_family, "sans");
        assert_eq!(legacy_detail.text_align, "start");
        assert!(!legacy_detail.is_bold);
        assert_eq!(legacy_detail.attachments.len(), 1);
        assert_eq!(
            legacy_detail.attachments[0].page_id.as_deref(),
            Some(legacy_detail.pages[0].id.as_str())
        );
        assert!(core.media_dir.join(&legacy_detail.attachments[0].rel_path).exists());

        let _ = std::fs::remove_dir_all(&dir);
    }
}
