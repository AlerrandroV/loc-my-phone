# Mantém todo o código do app (usamos reflexão em alguns pontos e componentes do manifest).
-keep class io.github.alerrandrov.locmyphone.** { *; }

# Shizuku: acessamos rikka.shizuku.Shizuku.newProcess por reflexão.
-keep class rikka.shizuku.** { *; }
-keep interface rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**
