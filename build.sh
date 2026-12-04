set -eo pipefail
AJ=/usr/lib/android-sdk/platforms/android-23/android.jar
rm -rf gen obj out && mkdir -p gen obj out
aapt package -f -m -J gen -M AndroidManifest.xml -S res -I $AJ
javac -nowarn -source 8 -target 8 -bootclasspath $AJ -classpath $AJ -d obj gen/app/view3d/stl/R.java src/app/view3d/stl/*.java
dalvik-exchange --dex --min-sdk-version=24 --output=out/classes.dex obj
aapt package -f -M AndroidManifest.xml -S res -A assets -I $AJ -F out/unsigned.apk
(cd out && aapt add unsigned.apk classes.dex >/dev/null)
zipalign -f -p 4 out/unsigned.apk out/aligned.apk
[ -f ../release.jks ] || keytool -genkeypair -keystore ../release.jks -storepass view3dstl -keypass view3dstl -alias view3d -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=3D Viewer" 2>/dev/null
apksigner sign --ks ../release.jks --ks-pass pass:view3dstl --ks-key-alias view3d --out out/3d-prosmotr.apk out/aligned.apk
apksigner verify --print-certs out/3d-prosmotr.apk | head -2
ls -la out/3d-prosmotr.apk
