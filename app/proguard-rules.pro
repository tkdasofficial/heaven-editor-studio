# ProGuard rules for HEAVEN EDITOR STUDIO
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Keep all JNI native methods and Core / Renderer bridges exact signatures
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
-keep class com.heaven.editor.studio.android.bridge.NativeCoreBridge { *; }
-keep class com.heaven.editor.studio.android.engine3d.NativeRendererBridge { *; }

# Keep Room database, entities, and DAOs
-keep class com.heaven.editor.studio.android.data.local.HeavenStudioDatabase { *; }
-keep class com.heaven.editor.studio.android.data.local.HeavenStudioDatabase_Impl { *; }
-keep class com.heaven.editor.studio.android.data.local.ProjectEntity { *; }
-keep class com.heaven.editor.studio.android.data.local.ProjectDao { *; }
-keep class * extends androidx.room.RoomDatabase
-keepclassmembers class * {
    @androidx.room.* <methods>;
}

# Keep domain enums used with JSON name()/valueOf serialization
-keep enum com.heaven.editor.studio.android.domain.model.** { *; }
-keep enum com.heaven.editor.studio.android.io.** { *; }

-dontwarn javax.annotation.**
-dontwarn org.slf4j.**
