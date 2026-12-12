#!/usr/bin/env bash
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true ]] || exit 2
tools="$ANDROID_HOME/build-tools/36.0.0"
shopt -s nullglob
debug=(app/build/outputs/apk/debug/Mean-v*-debug*.apk)
instrumentation=(app/build/outputs/apk/androidTest/debug/*.apk)
release=(app/build/outputs/apk/release/Mean-v*.apk)
[[ ${#debug[@]} == 1 && ${#instrumentation[@]} == 1 && ${#release[@]} == 1 ]] || {
  echo '::error::每个变体应当恰有一个 APK。'; exit 1;
}
# Recompress only previously compressed entries. Preserve mmap-able resources, native files and licenses.
small="$RUNNER_TEMP/Mean-packed.apk"
"$tools/zipalign" -f -z -P 16 4 "${release[0]}" "$small"
if [[ $(stat -c %s "$small") -lt $(stat -c %s "${release[0]}") ]]; then
  python3 .github/ci/apk-size.py "${release[0]}" "$small" "${debug[0]}"
  cp "$small" "${release[0]}"
else
  python3 .github/ci/apk-size.py "${release[0]}" "${release[0]}" "${debug[0]}"
fi
for apk in "${debug[0]}" "${release[0]}"; do
  manifest=$(apkanalyzer manifest print "$apk")
  [[ $(apkanalyzer manifest application-id "$apk") == io.github.wboat.mean ]]
  [[ $(apkanalyzer manifest min-sdk "$apk") == 34 ]]
  [[ "$manifest" == *'io.github.mangi.eta.mean.shell.MeanActivity'* ]]
  [[ "$manifest" != *'android:authorities="io.github.mangi.eta.'* ]]
  # 文件名携带提交号，交付的二进制文件必须包含 ARM64 且不掺杂其他架构。
  [[ "$apk" == *"+${GITHUB_SHA::12}.apk" ]]
  abis=$(unzip -Z1 "$apk" | awk -F/ '$1 == "lib" && $3 ~ /\.so$/ {print $2}' | sort -u)
  [[ "$abis" == arm64-v8a ]] || { echo "::error::ABI 不符合要求 $abis"; exit 1; }
  "$tools/zipalign" -c -P 16 4 "$apk"
done
testManifest=$(apkanalyzer manifest print "${instrumentation[0]}")
[[ "$testManifest" == *'android:targetPackage="io.github.wboat.mean"'* ]]
[[ "$testManifest" == *'androidx.test.runner.AndroidJUnitRunner'* ]]
[[ $(apkanalyzer manifest debuggable "${release[0]}") == false ]]
for apk in "${debug[0]}" "${instrumentation[0]}"; do
  "$tools/apksigner" verify "$apk"
done
mkdir -p candidate/debug candidate/unsigned
cp "${debug[0]}" candidate/debug/
cp "${instrumentation[0]}" candidate/debug/Mean-instrumentation.apk
cp "${release[0]}" candidate/unsigned/
cp apk-size.md candidate/unsigned/
for dir in candidate/debug candidate/unsigned; do
  (
    cd "$dir"
    printf '%s\n' "$GITHUB_SHA" > COMMIT
    sha256sum ./*.apk > SHA256SUMS
    cat SHA256SUMS >> "$GITHUB_STEP_SUMMARY"
  )
done
