# Keep Firebase model classes (reflection-based (de)serialization)
-keepclassmembers class com.tarek.guardian.data.** {
    <init>();
    <fields>;
}
-keepattributes Signature

# Keep osmdroid classes
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**
