# =====================================================================
# Mochibun Release R8 Rules
# Manifest components (Application, Activities, Services, BroadcastReceivers,
# InputMethodService, NotificationListenerService, AccessibilityService) and
# XML-inflated Views are kept automatically by AGP's aapt2 rules.
# kotlinx.serialization (kotlinx-serialization-common.pro) and libsu (core AAR)
# ship their own targeted consumer ProGuard rules.
# =====================================================================

# ViewModel subclasses instantiated reflectively by ViewModelProvider
-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    <init>();
    <init>(android.app.Application);
}

# LSPosed / Xposed entry points listed in assets/xposed_init.
# de.robv.android.xposed.** is compileOnly (provided at runtime by LSPosed).
-dontwarn de.robv.android.xposed.**
-keep class one.crinklecod.mochibun.xposed.MochibunKeyHook {
    public <init>();
    public void handleLoadPackage(de.robv.android.xposed.callbacks.XC_LoadPackage$LoadPackageParam);
}
-keep class one.crinklecod.mochibun.xposed.MochibunSystemUiHook {
    public <init>();
    public void handleLoadPackage(de.robv.android.xposed.callbacks.XC_LoadPackage$LoadPackageParam);
}
-keepclassmembers class * extends de.robv.android.xposed.XC_MethodHook {
    protected void beforeHookedMethod(de.robv.android.xposed.XC_MethodHook$MethodHookParam);
    protected void afterHookedMethod(de.robv.android.xposed.XC_MethodHook$MethodHookParam);
}
-keepclassmembers class * extends de.robv.android.xposed.XC_MethodReplacement {
    protected java.lang.Object replaceHookedMethod(de.robv.android.xposed.XC_MethodHook$MethodHookParam);
}

# Quickstep SystemUI AIDL binder interface (TouchInteractionService is kept by aapt2)
-keep interface com.android.systemui.shared.recents.IOverviewProxy { *; }
-keep class com.android.systemui.shared.recents.IOverviewProxy$Stub { *; }

# Keep generic signatures and runtime annotations required by kotlinx.serialization / kaml
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault,Signature,InnerClasses,EnclosingMethod

# Targeted serialization safety for Mochibun's @Serializable models (YAML themes,
# .mochibundle manifests, lid LED animations/rules, and custom stickers).
-if @kotlinx.serialization.Serializable class one.crinklecod.mochibun.**
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class one.crinklecod.mochibun.**
-keep class <1>$$serializer {
    *;
}

# Optional JVM / platform references in Compose tooling & kaml
-dontwarn androidx.compose.**
-dontwarn com.charleskorn.kaml.**
