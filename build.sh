#!/bin/bash
# Manual build pipeline: aapt2 + javac + d8 + zipalign + apksigner
# Requires JDK 17 and Android SDK (platform-34, build-tools 34).
# Set JAVA_HOME and ANDROID_HOME, and point KEYSTORE to your own keystore.
set -e
cd "$(dirname "$0")"
export PATH=$JAVA_HOME/bin:$PATH
BT=$ANDROID_HOME/build-tools/34.0.0
AJ=$ANDROID_HOME/platforms/android-34/android.jar
KEYSTORE=${KEYSTORE:-./debug.keystore}
rm -rf build/classes build/gen && mkdir -p build/classes build/gen
$BT/aapt2 compile --dir app/res -o build/res.zip
$BT/aapt2 link -o build/base.apk -I $AJ --manifest app/AndroidManifest.xml --java build/gen build/res.zip
javac -encoding UTF-8 -source 8 -target 8 -cp $AJ:libs/zxing-core.jar -d build/classes $(find app/src build/gen -name '*.java')
$BT/d8 --lib $AJ --output build $(find build/classes -name '*.class') libs/zxing-core.jar
cp build/base.apk build/app.apk
(cd build && zip -q app.apk classes.dex)
$BT/zipalign -f 4 build/app.apk build/aligned.apk
$BT/apksigner sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android --ks-key-alias debug --out 2fa-authenticator.apk build/aligned.apk
$BT/apksigner verify 2fa-authenticator.apk
ls -l 2fa-authenticator.apk
