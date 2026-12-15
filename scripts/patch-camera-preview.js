const fs = require('fs');
const p = 'node_modules/@capacitor-community/camera-preview/android/build.gradle';
if (fs.existsSync(p)) {
  let s = fs.readFileSync(p, 'utf8');
  s = s.replace(/proguard-android\.txt/g, 'proguard-android-optimize.txt');
  fs.writeFileSync(p, s);
  console.log('patched camera-preview proguard file');
}
