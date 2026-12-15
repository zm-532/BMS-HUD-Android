-keepattributes *Annotation*
# 匿名闪退诊断需要文件与行号；不保留局部变量和值，不影响业务数据安全。
-keepattributes SourceFile,LineNumberTable
-keep class com.bmshud.app.ble.** { *; }
-keep class com.bmshud.app.protocol.** { *; }

# 腾讯定位 SDK 通过反射和动态组件加载，发布包保留其公开 API 与内部运行时。
-keep class com.tencent.map.geolocation.** { *; }
-keep class c.t.m.** { *; }
