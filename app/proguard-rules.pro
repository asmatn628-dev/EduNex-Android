-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes *Annotation*

# Keep EduNex API and offline sync data models for Gson reflection
-keep class edu.oakridge.campus.model.** { *; }
-keep class edu.oakridge.campus.data.CampusRepository$** { *; }

# Gson rules
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
