//! Data models shared between the Rust core and the Kotlin UI via UniFFI.
//! Only small DTOs cross the FFI boundary — never whole media files.

use serde::{Deserialize, Serialize};

#[derive(Debug, uniffi::Error)]
pub enum NoteError {
    Io { msg: String },
    Db { msg: String },
    NotFound { msg: String },
    Invalid { msg: String },
    Package { msg: String },
}

impl std::fmt::Display for NoteError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            NoteError::Io { msg } => write!(f, "io error: {msg}"),
            NoteError::Db { msg } => write!(f, "database error: {msg}"),
            NoteError::NotFound { msg } => write!(f, "not found: {msg}"),
            NoteError::Invalid { msg } => write!(f, "invalid input: {msg}"),
            NoteError::Package { msg } => write!(f, "package error: {msg}"),
        }
    }
}

impl std::error::Error for NoteError {}

impl From<rusqlite::Error> for NoteError {
    fn from(e: rusqlite::Error) -> Self {
        NoteError::Db { msg: e.to_string() }
    }
}

impl From<std::io::Error> for NoteError {
    fn from(e: std::io::Error) -> Self {
        NoteError::Io { msg: e.to_string() }
    }
}

impl From<serde_json::Error> for NoteError {
    fn from(e: serde_json::Error) -> Self {
        NoteError::Package { msg: e.to_string() }
    }
}

impl From<zip::result::ZipError> for NoteError {
    fn from(e: zip::result::ZipError) -> Self {
        NoteError::Package { msg: e.to_string() }
    }
}

pub type NoteResult<T> = Result<T, NoteError>;

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum SortField {
    UpdatedAt,
    CreatedAt,
    Title,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum SortDirection {
    Asc,
    Desc,
}

#[derive(Clone, Debug, Default, Serialize, Deserialize, uniffi::Record)]
pub struct NoteSummary {
    pub id: String,
    pub title: String,
    pub folder_id: Option<String>,
    pub is_starred: bool,
    pub page_count: i64,
    pub created_at: i64,
    pub updated_at: i64,
    /// Page used to render the lazy thumbnail in the list.
    pub thumb_page_id: Option<String>,
    /// First ~240 chars of page 0, drawn as tiny text in the list thumbnail
    /// (avoids loading any bitmap just to render the list on weak devices).
    pub preview_text: String,
}

#[derive(Clone, Debug, Default, Serialize, Deserialize, uniffi::Record)]
pub struct PageDto {
    pub id: String,
    pub note_id: String,
    pub page_index: i64,
    pub body_text: String,
    pub strokes_json: Option<String>,
    pub updated_at: i64,
}

#[derive(Clone, Debug, Default, Serialize, Deserialize, uniffi::Record)]
pub struct AttachmentDto {
    pub id: String,
    pub note_id: String,
    pub page_id: Option<String>,
    /// IMAGE | CAMERA | PDF | AUDIO | DRAWING | TEXT_BOX
    pub kind: String,
    /// File name only, resolved against the media dir given to `NoteCore::new`.
    pub rel_path: String,
    pub mime: String,
    pub size_bytes: i64,
    pub width: i64,
    pub height: i64,
    pub duration_ms: Option<i64>,
}

#[derive(Clone, Debug, Default, Serialize, Deserialize, uniffi::Record)]
pub struct FolderDto {
    pub id: String,
    pub parent_id: Option<String>,
    pub name: String,
    pub sort_order: i64,
    pub created_at: i64,
    pub updated_at: i64,
}

#[derive(Clone, Debug, Default, Serialize, Deserialize, uniffi::Record)]
pub struct TagDto {
    pub id: String,
    pub name: String,
}

#[derive(Clone, Debug, Default, Serialize, Deserialize, uniffi::Record)]
pub struct NoteDetail {
    pub id: String,
    pub title: String,
    pub folder_id: Option<String>,
    pub is_starred: bool,
    pub template: String,
    /// Note-level text format (persisted so formatting survives reopening).
    pub font_size: i64,
    /// sans | serif | mono
    pub font_family: String,
    /// start | center | end
    pub text_align: String,
    pub is_bold: bool,
    pub page_count: i64,
    pub created_at: i64,
    pub updated_at: i64,
    pub pages: Vec<PageDto>,
    pub attachments: Vec<AttachmentDto>,
    pub tags: Vec<TagDto>,
}

#[derive(Clone, Debug, Default, uniffi::Record)]
pub struct ListResult {
    pub items: Vec<NoteSummary>,
    pub total: i64,
    pub has_more: bool,
}

fn default_font_size() -> i64 {
    17
}

fn default_font_family() -> String {
    "sans".into()
}

fn default_text_align() -> String {
    "start".into()
}

/// On-disk payload of a `.mnote` file (ZIP: manifest.json + note.json + media/).
/// Format fields use serde defaults so old v1 packages still import.
#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct PackageNote {
    pub title: String,
    pub is_starred: bool,
    pub template: String,
    #[serde(default = "default_font_size")]
    pub font_size: i64,
    #[serde(default = "default_font_family")]
    pub font_family: String,
    #[serde(default = "default_text_align")]
    pub text_align: String,
    #[serde(default)]
    pub is_bold: bool,
    pub tags: Vec<String>,
    pub pages: Vec<PackagePage>,
    pub attachments: Vec<PackageAttachment>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct PackagePage {
    pub body_text: String,
    pub strokes_json: Option<String>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct PackageAttachment {
    pub kind: String,
    pub rel_path: String,
    pub mime: String,
    pub size_bytes: i64,
    pub width: i64,
    pub height: i64,
    pub duration_ms: Option<i64>,
    pub page_index: Option<i64>,
}
