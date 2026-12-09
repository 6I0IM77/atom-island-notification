#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
SDK=/home/user/tools/android-sdk
BT=$SDK/build-tools/37.0.0
AJ=$SDK/platforms/android-37.0/android.jar
JDK=/home/user/tools/jdk-21.0.13.1+2
KS=/home/user/tools/keystore/notify.jks

rm -rf build
mkdir -p build/gen build/classes build/dex

$BT/aapt2 compile --dir res -o build/res.zip
$BT/aapt2 link -o build/base.apk -I "$AJ" \
  --manifest AndroidManifest.xml -R build/res.zip --auto-add-overlay \
  --java build/gen --custom-package com.spark.liveisland \
  --min-sdk-version 31 --target-sdk-version 36 \
  --version-code 100118 --version-name 1.0.3

CP="$AJ:lib/shizuku-api.jar:lib/shizuku-aidl.jar:lib/shizuku-provider.jar"
$JDK/bin/javac -source 8 -target 8 -Xlint:-options \
  -classpath "$CP" -d build/classes \
  $(find src build/gen -name "*.java")

$BT/d8 --lib "$AJ" --min-api 31 --output build/dex \
  $(find build/classes -name "*.class") lib/shizuku-api.jar lib/shizuku-aidl.jar lib/shizuku-provider.jar

cp build/base.apk build/unsigned.apk
( cd build/dex && zip -q ../unsigned.apk classes*.dex )

$BT/zipalign -f 4 build/unsigned.apk build/aligned.apk
$BT/apksigner sign --ks "$KS" --ks-pass pass:android --ks-key-alias notify \
  --out build/live-island-maps.apk build/aligned.apk
$BT/apksigner verify --print-certs build/live-island-maps.apk | head -3
echo OK; ls -l build/live-island-maps.apk
