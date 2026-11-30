# regras do R8 (release) — a biblioteca usa JNI, então mantemos tudo
-keep class com.yausername.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-dontwarn org.slf4j.**
