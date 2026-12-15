# ★ 2026-12-15：release 开启 R8 代码压缩，保留必要符号避免裁剪过度。
# Compose / Media3 / OkHttp 均有 consumer rules，这里只补我们自己的反射/序列化入口。

# 保留 Compose 生成代码与 Material3
-dontwarn androidx.compose.**
-keep class androidx.compose.** { *; }

# Media3 ExoPlayer（反射实例化渲染器/解码器）
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# 我们的 Application / Activity / ViewModel 入口（Android 组件不能混淆名字）
-keep class com.yuantv.live.MainActivity { *; }
-keep class com.yuantv.live.core.BootViewModel { *; }

# data class 若将来用反射序列化，保留（当前手动 JSONObject，保守起见）
-keep class com.yuantv.live.core.Models** { *; }
-keepclassmembers class * {
    @androidx.compose.runtime.Composable <methods>;
}
