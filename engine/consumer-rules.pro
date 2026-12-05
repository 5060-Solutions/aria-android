# JNA + UniFFI bindings (Rust core, uniffi/aria_mobile/aria_mobile.kt)
#
# JNA binds native symbols to Java method names reflectively, reads Structure
# fields by name (@Structure.FieldOrder), and calls Callback implementations
# through their single public method. The JNA AAR ships no consumer rules, so
# nothing it reflects on may be renamed or removed.
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.Structure {
    public <fields>;
    public <init>(...);
}
-dontwarn java.awt.**

# The generated bindings: the UniffiLib Library interface (method names are the
# native symbol names), RustBuffer/ForeignFuture Structures, the
# callback-interface vtables (Callback subclasses invoked from Rust), and the
# exception/record classes the Rust side lifts by name. Keeping the package
# whole is the only safe option for generated FFI glue.
-keep class uniffi.aria_mobile.** { *; }
-keep interface uniffi.aria_mobile.** { *; }
-keep class * implements com.sun.jna.Library { *; }
-keep class * implements com.sun.jna.Callback { *; }
