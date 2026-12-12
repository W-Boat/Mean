#!/usr/bin/env bash
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true ]] || exit 2
mkdir -p web-preview
node --test web/test/*.test.mjs 2>&1 | tee web-tests.log
tools="$RUNNER_TEMP/mean-web-tools"
npm install --prefix "$tools" --no-audit --no-fund --ignore-scripts playwright-core@1.58.2 esbuild@0.27.3
if ! fc-list :lang=zh | grep . >/dev/null; then
  sudo apt-get update -qq
  sudo apt-get install -y -qq fonts-noto-cjk
fi
NODE_PATH="$tools/node_modules" node .github/ci/web-preview.cjs 2>&1 | tee -a web-tests.log
zip -qr Mean-Web.zip Mean-Web
