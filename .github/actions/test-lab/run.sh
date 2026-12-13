#!/usr/bin/env bash
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true ]] || exit 2
[[ $MODE == instrumentation || $MODE == robo ]]
[[ $BUCKET =~ ^[a-z0-9][a-z0-9._-]+[a-z0-9]$ && $PROJECT =~ ^[a-z][a-z0-9-]+$ ]]
[[ $DEVICES =~ ^[A-Za-z0-9_.-]+:[0-9]+(,[A-Za-z0-9_.-]+:[0-9]+)*$ ]] || {
  echo '::error::MEAN_FTL_DEVICES 应为逗号分隔的 modelId:versionId。'; exit 1;
}
IFS=, read -ra selected <<< "$DEVICES"
mkdir -p evidence
shopt -s nullglob
apks=(candidate/Mean-v*.apk)
[[ ${#apks[@]} == 1 ]]
catalog="$RUNNER_TEMP/android-catalog.json"
curl --fail --silent --show-error --retry 2 \
  -H "Authorization: Bearer $(gcloud auth print-access-token)" \
  "https://testing.googleapis.com/v1/testEnvironmentCatalog/ANDROID?projectId=$PROJECT" > "$catalog"

devices=()
declare -A used
for entry in "${selected[@]}"; do
  [[ -z "${used[$entry]:-}" ]] || { echo "::error::重复设备 $entry"; exit 1; }
  used[$entry]=1
  model=${entry%:*}
  version=${entry#*:}
  jq -ce --arg id "$model" --arg version "$version" '
    .androidDeviceCatalog as $c |
    $c.versions[] | select(.id == $version and .apiLevel >= 34) | .apiLevel as $api |
    $c.models[] | select(.id == $id and .form == "PHYSICAL") |
    select(.supportedVersionIds | index($version)) |
    select(.supportedAbis | any(. == "arm64-v8a" or . == ($version + ":arm64-v8a"))) |
    {id, name, manufacturer, form, supportedAbis, version: $version, apiLevel: $api}
  ' "$catalog" >> evidence/selection.jsonl || {
    echo "::error::设备 $entry 不符合实际在册的 Android 14+ ARM64 真机要求。"; exit 1;
  }
  devices+=(--device "model=$model,version=$version,locale=zh_CN,orientation=portrait")
done

if [[ $MODE == instrumentation ]]; then
  test -s candidate/Mean-instrumentation.apk
  args=(--test candidate/Mean-instrumentation.apk --timeout 20m
    --environment-variables "meanSha=$GITHUB_SHA,meanRun=$GITHUB_RUN_ID,meanAttempt=$GITHUB_RUN_ATTEMPT"
    --directories-to-pull /sdcard/Android/data/io.github.wboat.mean/files/mean-evidence)
else
  args=(--timeout 2m --no-auto-google-login)
fi

dest="mean/$GITHUB_SHA/$GITHUB_RUN_ID-$GITHUB_RUN_ATTEMPT/$MODE"
printf 'Firebase Test Lab · %s · %s\n\n' "$MODE" "$DEVICES" >> "$GITHUB_STEP_SUMMARY"
# 命令保持同步，CLI 退出码与测试结果共同决定是否放行。失败也要保留证据。
status=0
gcloud firebase test android run --quiet --project "$PROJECT" --type "$MODE" \
  --app "${apks[0]}" "${args[@]}" "${devices[@]}" \
  --results-bucket "gs://$BUCKET" --results-dir "$dest" \
  --record-video --performance-metrics --num-flaky-test-attempts 0 \
  2>&1 | tee evidence/run.log || status=$?
gcloud storage cp --recursive "gs://$BUCKET/$dest" evidence/ || {
  echo '::error::缺少可下载的真机报告。'; exit 1;
}
python3 .github/ci/device-evidence.py "$MODE"
if ((status != 0)); then exit "$status"; fi
if [[ $MODE == instrumentation ]]; then
  python3 .github/ci/assert-junit.py evidence io.github.mangi.eta.mean. "${#selected[@]}"
fi
if ! find evidence -type f -name '*.mp4' -size +0c -print -quit | grep -q .; then
  echo '::error::本次 Test Lab 没有可用的真机录像。'; exit 1
fi
