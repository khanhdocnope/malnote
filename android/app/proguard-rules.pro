# UniFFI / JNA bindings loaded reflectively from the Rust .so
-keep class uniffi.** { *; }
-keep class com.sun.jna.** { *; }
-dontwarn com.sun.jna.**
