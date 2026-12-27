# 睡眠日记 App 开发环境（全部指向 E 盘）
$env:ANDROID_HOME   = "E:\Android\android-sdk"
$env:ANDROID_SDK_ROOT = "E:\Android\android-sdk"
$env:ANDROID_USER_HOME = "E:\Android\user-home"
$env:GRADLE_USER_HOME = "E:\Android\gradle-home"
$env:JAVA_HOME = "E:\JAVA"
$env:Path = "E:\Android\android-sdk\platform-tools;E:\Android\android-sdk\cmdline-tools\latest\bin;E:\JAVA\bin;" + $env:Path
