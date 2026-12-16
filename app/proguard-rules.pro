# ProGuard / R8 rules for Hinter

# Preserve source file and line numbers for crash logs.
-keepattributes SourceFile,LineNumberTable

# Shizuku UserService instantiated reflectively in the root process.
-keep class dev.grumb13.hinter.services.RootService {
    public <init>(android.content.Context);
    public <init>();
}

# AIDL Binder interfaces, stubs, and proxies.
-keep interface dev.grumb13.hinter.** implements android.os.IInterface { *; }
-keep class dev.grumb13.hinter.** implements android.os.IInterface { *; }
-keep class dev.grumb13.hinter.**$Stub { *; }
-keep class dev.grumb13.hinter.**$Stub$Proxy { *; }
