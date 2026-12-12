# 轻映TV 混淆规则（release 用）
# Media3 / ExoPlayer / OkHttp 自带 consumer rules，这里补充业务相关

# kotlinx-serialization 数据模型（含嵌套类型）
-keep @kotlinx.serialization.Serializable class * { *; }
-keep class com.qingying.tv.data.model.** { *; }
-keepclassmembers class * implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator CREATOR;
}
# ViewBinding / 反射访问保留
-keep class com.qingying.tv.databinding.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
