#!/usr/bin/env bash
set -eu
apt-get update -qq
DEBIAN_FRONTEND=noninteractive apt-get install -qq -y libglib2.0-0 libgl1-mesa-glx >/dev/null
pip install -q --no-cache-dir "rembg[cpu,cli]"
cd /work
for f in fox.png rabbit.png crocodile.png bear.png; do
  echo "Processing $f"
  rembg i "$f" "/tmp/out.png"
  mv /tmp/out.png "$f"
done
echo "Done."