#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly OUT="$ROOT_DIR/feature/stage/src/main/assets/character/placeholder_v1"
readonly VISUAL="$ROOT_DIR/feature/stage/src/test/resources/visual"

mkdir -p "$OUT"/{background,back_hair,face_base,eyes,brows,mouth,cheeks,front_hair,effects} "$VISUAL"

convert -size 2856x1280 'xc:#d9ece8' -depth 8 "$OUT/background/background__idle__000.png"
convert -size 1400x1050 xc:none -fill '#30343f' -draw 'ellipse 700,540 600,500 0,360' -depth 8 "$OUT/back_hair/back_hair__idle__000.png"
convert -size 1000x900 xc:none -fill '#f4c9b8' -stroke '#30343f' -strokewidth 18 -draw 'ellipse 500,450 445,420 0,360' -depth 8 "$OUT/face_base/face_base__base__000.png"

make_eyes() {
  local variant="$1"
  shift
  convert -size 600x180 xc:none -fill '#ffffff' -stroke '#30343f' -strokewidth 12 "$@" -depth 8 "$OUT/eyes/eyes__${variant}__000.png"
}
make_eyes open -draw 'ellipse 140,92 110,62 0,360 ellipse 460,92 110,62 0,360' -fill '#5e81ac' -draw 'circle 140,90 140,125 circle 460,90 460,125'
make_eyes half -draw 'ellipse 140,105 110,40 0,360 ellipse 460,105 110,40 0,360'
make_eyes closed -fill none -draw "path 'M 35,100 Q 140,155 245,100' path 'M 355,100 Q 460,155 565,100'"
make_eyes look_left -draw 'ellipse 140,92 110,62 0,360 ellipse 460,92 110,62 0,360' -fill '#5e81ac' -draw 'circle 100,90 100,125 circle 420,90 420,125'
make_eyes look_right -draw 'ellipse 140,92 110,62 0,360 ellipse 460,92 110,62 0,360' -fill '#5e81ac' -draw 'circle 180,90 180,125 circle 500,90 500,125'
make_eyes smile -fill none -draw "path 'M 30,115 Q 140,25 250,115' path 'M 350,115 Q 460,25 570,115'"
make_eyes wide -draw 'ellipse 140,90 105,80 0,360 ellipse 460,90 105,80 0,360'

for variant in neutral soft annoyed worried happy; do
  case "$variant" in
    neutral) draw='line 40,60 240,60 line 360,60 560,60' ;;
    soft) draw="path 'M 40,75 Q 140,35 240,65' path 'M 360,65 Q 460,35 560,75'" ;;
    annoyed) draw='line 45,35 240,85 line 360,85 555,35' ;;
    worried) draw='line 45,80 240,35 line 360,35 555,80' ;;
    happy) draw="path 'M 40,65 Q 140,20 240,55' path 'M 360,55 Q 460,20 560,65'" ;;
  esac
  convert -size 600x110 xc:none -stroke '#30343f' -strokewidth 18 -fill none -draw "$draw" -depth 8 "$OUT/brows/brows__${variant}__000.png"
done

convert -size 300x160 xc:none -stroke '#7b3f57' -strokewidth 14 -fill none -draw 'line 80,85 220,85' -depth 8 "$OUT/mouth/mouth__closed__000.png"
convert -size 300x160 xc:none -stroke '#7b3f57' -strokewidth 14 -fill '#cf7189' -draw 'ellipse 150,88 65,33 0,360' -depth 8 "$OUT/mouth/mouth__talk_a__000.png"
convert -size 300x160 xc:none -stroke '#7b3f57' -strokewidth 14 -fill '#cf7189' -draw 'ellipse 150,90 80,25 0,360' -depth 8 "$OUT/mouth/mouth__talk_b__000.png"
convert -size 300x160 xc:none -stroke '#7b3f57' -strokewidth 14 -fill '#cf7189' -draw 'ellipse 150,85 40,50 0,360' -depth 8 "$OUT/mouth/mouth__talk_o__000.png"
convert -size 300x160 xc:none -stroke '#7b3f57' -strokewidth 14 -fill none -draw "path 'M 60,65 Q 150,145 240,65'" -depth 8 "$OUT/mouth/mouth__smile__000.png"
convert -size 300x160 xc:none -stroke '#7b3f57' -strokewidth 14 -fill none -draw "path 'M 90,110 Q 150,45 210,110'" -depth 8 "$OUT/mouth/mouth__pout__000.png"
convert -size 300x160 xc:none -stroke '#7b3f57' -strokewidth 14 -fill none -draw "path 'M 70,85 Q 150,105 230,85'" -depth 8 "$OUT/mouth/mouth__sigh__000.png"
convert -size 300x160 xc:none -fill '#7b3f57' -draw 'circle 150,85 150,98' -depth 8 "$OUT/mouth/mouth__small__000.png"

convert -size 700x250 xc:none -depth 8 "$OUT/cheeks/cheeks__none__000.png"
convert -size 700x250 xc:none -fill '#ee8d9d80' -draw 'ellipse 100,145 80,55 0,360 ellipse 600,145 80,55 0,360' -depth 8 "$OUT/cheeks/cheeks__blush__000.png"
convert -size 700x250 xc:none -stroke '#b04a5a' -strokewidth 10 -draw 'line 30,120 130,80 line 70,180 170,140 line 530,80 630,120 line 570,140 670,180' -depth 8 "$OUT/cheeks/cheeks__stress__000.png"
convert -size 1100x330 xc:none -fill '#454b5b' -draw "path 'M 0,0 L 1100,0 L 980,145 L 820,70 L 690,190 L 560,65 L 410,185 L 260,75 L 100,155 Z'" -depth 8 "$OUT/front_hair/front_hair__idle__000.png"

convert -size 1100x500 xc:none -depth 8 "$OUT/effects/effects__none__000.png"
convert -size 1100x500 xc:none -fill '#f2c94c' -draw 'polygon 160,30 180,85 235,100 180,115 160,170 140,115 85,100 140,85 polygon 900,260 915,300 955,315 915,330 900,370 885,330 845,315 885,300' -depth 8 "$OUT/effects/effects__sparkle__000.png"
convert -size 1100x500 xc:none -fill '#6fb6d9' -draw "path 'M 930,30 Q 850,150 930,190 Q 1010,150 930,30 Z'" -depth 8 "$OUT/effects/effects__sweat__000.png"
for frame in 0 1 2 3; do
  opacity=$((35 + frame * 12))
  radius=$((35 + frame * 12))
  convert -size 1100x500 xc:none -stroke "rgba(255,255,255,0.${opacity})" -strokewidth 10 -fill none -draw "circle 550,430 550,$((430-radius))" -depth 8 "$OUT/effects/effects__breath__00${frame}.png"
done

convert -size 1000x900 xc:none -fill white -draw 'ellipse 500,450 445,420 0,360' -depth 8 "$VISUAL/face_mask_v1.png"

# Disable palette/bit-depth optimization so the fixtures exercise the production RGBA8 decode path.
while IFS= read -r png; do
  temporary="${png}.normalized.png"
  if [[ "$png" == */background/* ]]; then
    convert "$png" -depth 8 -define png:color-type=2 "PNG24:$temporary"
  else
    convert "$png" -depth 8 -define png:color-type=6 "PNG32:$temporary"
  fi
  mv -f "$temporary" "$png"
done < <(find "$OUT" -type f -name '*.png' -print | sort)

temporary_mask="${VISUAL}/face_mask_v1.normalized.png"
convert "$VISUAL/face_mask_v1.png" -depth 8 -define png:color-type=6 "PNG32:$temporary_mask"
mv -f "$temporary_mask" "$VISUAL/face_mask_v1.png"
