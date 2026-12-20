# R8 rules for the "profile" build (and for release builds with R8).
# OkHttp, Coil 3, Media3 and kotlinx.serialization already ship their own rules in their AARs/JARs.

# Readable file names and line numbers in stack traces of the profile build.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# smbj: events go through mbassador, which finds @Handler methods by reflection;
# SMB2 packets and ASN.1 structures are also built through enums/reflection.
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# BouncyCastle (MD4/HMAC/AES-CMAC for NTLM and SMB signing): the JCE provider registers classes by name.
-keep class org.bouncycastle.** { *; }

# Models saved as JSON (library, user state and profiles): the kotlinx.serialization rules already keep the generated
# serializers (JSON key names are strings inside them); this is just an extra guarantee.
-keep,includedescriptorclasses class it.homecinema.tv.library.model.**$$serializer { *; }
-keep,includedescriptorclasses class it.homecinema.tv.user.model.**$$serializer { *; }
-keep,includedescriptorclasses class it.homecinema.tv.profile.**$$serializer { *; }
-keepclassmembers class it.homecinema.tv.library.model.** { *** Companion; }
-keepclassmembers class it.homecinema.tv.user.model.** { *** Companion; }
-keepclassmembers class it.homecinema.tv.profile.** { *** Companion; }

# Desktop JVM classes that Android lacks, referenced from code paths the app does not use
# (mbassador EL filters, smbj Kerberos/GSS authentication). From R8's missing_rules.txt.
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
