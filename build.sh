#!/usr/bin/env bash
# Build Vigor APK without Gradle/AGP: kotlinc -> dx -> aapt2 -> zipalign -> apksigner
set -euo pipefail
cd "$(dirname "$0")"
ANDROID_JAR=${ANDROID_JAR:-/opt/android-sdk/platforms/android-35/android.jar}
RES_JAR=${RES_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
KOTLINC=${KOTLINC:-/opt/kotlinc-dl/kotlinc}
OUT=build
rm -rf $OUT && mkdir -p $OUT/classes $OUT/res $OUT/dex
SRC=app/src/main

echo "> resurse"
aapt2 compile --dir $SRC/res -o $OUT/res/
aapt2 link -I "$RES_JAR" --manifest $SRC/AndroidManifest.xml \
  --min-sdk-version 26 --target-sdk-version 28 --version-code 40 --version-name 3.13 \
  -A $SRC/assets --auto-add-overlay -o $OUT/base.apk $OUT/res/*.flat

echo "> kotlin"
"$KOTLINC/bin/kotlinc" $(find $SRC/java -name '*.kt') -classpath "$ANDROID_JAR" \
  -jvm-target 1.8 -Xlambdas=class -Xsam-conversions=class -Xno-param-assertions -Xno-call-assertions \
  -Xno-receiver-assertions -nowarn -d $OUT/classes

echo "> dex"
# stdlib fără META-INF/versions (module-info pentru Java 9+)
mkdir -p $OUT/stdlib && (cd $OUT/stdlib && unzip -q -o "$KOTLINC/lib/kotlin-stdlib.jar" -x 'META-INF/*')
dalvik-exchange --dex --min-sdk-version=26 --output=$OUT/dex/classes.dex $OUT/classes $OUT/stdlib

echo "> apk"
cp $OUT/base.apk $OUT/unsigned.apk
(cd $OUT/dex && zip -q ../unsigned.apk classes.dex)
zipalign -f 4 $OUT/unsigned.apk $OUT/aligned.apk
KS=${KS:-/mnt/project-files/vigor/.signing/vigor.keystore}
[ -f "$KS" ] || keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias vigor \
  -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Vigor Debug" >/dev/null 2>&1
apksigner sign --ks "$KS" --ks-pass pass:android --key-pass pass:android --ks-key-alias vigor \
  --out $OUT/vigor.apk $OUT/aligned.apk
apksigner verify $OUT/vigor.apk && ls -la $OUT/vigor.apk
