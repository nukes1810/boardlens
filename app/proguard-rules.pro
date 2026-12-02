# JNI entry points used by native code.
-keepclasseswithmembernames class * {
    native <methods>;
}

# The board parser bridge, spelled out: libopenboardview.so registers its
# methods as Java_com_coppertrace_viewer_core_BoardNative_parse and friends, so
# renaming or removing that class turns the first board open into an
# UnsatisfiedLinkError. The generic rule above keeps the method names; this one
# keeps the class itself from being removed or repackaged.
-keep class com.coppertrace.viewer.core.BoardNative { *; }
