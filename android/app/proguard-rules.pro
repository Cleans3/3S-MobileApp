# Release logging is stripped: nothing the app or a library logs survives R8 (tokens and PII are never logged anyway).
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
    public static int println(...);
    public static boolean isLoggable(java.lang.String, int) return false;
}

# ML Kit (barcode scanner) creates its registrars by name through their no-arg constructor. The library's own rule keeps only
# the class, and R8 full mode then drops the constructor: BarcodeScanning.getClient throws a NullPointerException.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }

# Retrofit reads annotations and generic signatures reflectively; DTO serializers are kept by the serialization library's own rules.
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# CCCD login: JMRTD and BouncyCastle look up algorithms, ASN.1 and provider classes by name.
-keep class org.bouncycastle.** { *; }
-keep class org.jmrtd.** { *; }
-keep class net.sf.scuba.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn org.jmrtd.**
-dontwarn net.sf.scuba.**
-dontwarn javax.naming.**
