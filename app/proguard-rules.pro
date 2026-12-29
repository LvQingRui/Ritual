# XMS 1.4 builds an IPC proxy with java.lang.reflect.Proxy. Keep its internal
# binder interface and callbacks as well as the SDK's public consumer rules.
-keep class com.xiaomi.xms.wearable.** { *; }
