# Keep annotated serialization models used by the Python bridge, playback codec and cache.
-keepattributes *Annotation*, InnerClasses, EnclosingMethod, Signature, Exceptions, AnnotationDefault
-keep class com.tubeflow.app.domain.model.** { *; }
-keep class com.tubeflow.app.data.extraction.** { *; }
-keep class com.tubeflow.app.data.settings.CachedHomeFeed { *; }
-keep class com.tubeflow.app.data.github.** { *; }
-keep class com.tubeflow.app.playback.PlaybackStream { *; }
-keep class com.tubeflow.app.playback.PlaybackPayload { *; }
-keep class com.tubeflow.app.playback.PlaybackPayloadCodec { *; }

# Room entities/DAOs are referenced by generated code.
-keep class com.tubeflow.app.data.database.** { *; }

# Navigation graph and manifest instantiate these by name.
-keep class com.tubeflow.app.ui.** extends android.app.Activity { *; }
-keep class com.tubeflow.app.ui.** extends androidx.fragment.app.Fragment { *; }
-keep class com.tubeflow.app.playback.PlaybackService { *; }

# Embedded Python runtime uses reflection internally.
-keep class com.chaquo.python.** { *; }
-dontwarn com.chaquo.python.**

# Kotlin serialization generated serializers.
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
