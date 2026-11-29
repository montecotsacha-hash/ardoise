#!/usr/bin/env bash
# Aligne le dépôt sur l'APK réellement attaché à la release.
#
# Pourquoi : le build local et celui de la CI ne sont jamais identiques octet
# pour octet. Tant que le site et PUBLICATION.md étaient réécrits à la main
# après chaque publication, il fallait un second commit manuel — et l'oubli
# laissait le dépôt annoncer l'empreinte d'un binaire que personne ne pouvait
# télécharger.
#
# Ce script prend l'artefact PUBLIÉ (l'APK de la release et son
# SHA256SUMS.txt), vérifie que l'empreinte correspond bien au fichier, le copie
# dans public/, met PUBLICATION.md et l'empreinte de deploy/ à jour, puis
# contrôle que l'ensemble concorde. Lancé une seconde fois, il ne change rien.
#
# Usage :
#   bash scripts/align-release.sh <Ardoise.apk> <SHA256SUMS.txt>
#   bun run align:release -- dist/release/Ardoise.apk dist/release/SHA256SUMS.txt
#
# En CI, le workflow télécharge ces deux fichiers depuis la release qu'il vient
# de créer : c'est l'artefact téléchargeable qui fait foi, pas la sortie Gradle.
set -euo pipefail

repo=$(cd "$(dirname "$0")/.." && pwd)
cd "$repo"

die() {
  echo "::error::$*" >&2
  exit 1
}

apk=${1:-}
sums=${2:-}
[ -n "$apk" ] && [ -n "$sums" ] ||
  die "usage : scripts/align-release.sh <Ardoise.apk> <SHA256SUMS.txt>"
[ -f "$apk" ] || die "APK introuvable : $apk"
[ -f "$sums" ] || die "SHA256SUMS.txt introuvable : $sums"

# `sha256sum` écrit « <hex>  Ardoise.apk » ; certains outils ajoutent `*`.
read_sum() { sed -n "s/^\([0-9a-f]\{64\}\)[ *]*$1\$/\1/p" "$sums" | head -1; }

apk_sum=$(read_sum 'Ardoise\.apk')
aab_sum=$(read_sum 'Ardoise\.aab')
[ -n "$apk_sum" ] || die "$sums ne publie pas l'empreinte d'Ardoise.apk"

actual=$(sha256sum "$apk" | cut -d' ' -f1)
[ "$actual" = "$apk_sum" ] ||
  die "l'APK ($actual) n'est pas celui décrit par $sums ($apk_sum)"
echo "[align] artefact de la release : $(wc -c <"$apk" | tr -d ' ') octets, sha256 $apk_sum"

# 1. Le binaire du dépôt — donc celui que le site dépose — devient l'artefact.
install -m 644 "$apk" public/Ardoise.apk

# 2. PUBLICATION.md publie l'empreinte du binaire servi, jamais celle d'un
#    build local. Le libellé sert d'ancre : aucune autre ligne ne bouge.
publish() {
  local label=$1 sum=$2
  [ -n "$sum" ] || return 0
  grep -q "\`$label\`" PUBLICATION.md || die "PUBLICATION.md ne mentionne pas $label"
  sed -i -E "s/(\`$label\`[^\`]*SHA-256 \`)[0-9a-f]{64}/\1$sum/" PUBLICATION.md
  grep -q "$sum" PUBLICATION.md || die "PUBLICATION.md n'a pas pris l'empreinte de $label"
}
publish 'Ardoise\.apk' "$apk_sum"
publish 'Ardoise\.aab' "$aab_sum"

# 3. L'empreinte de deploy/ décrit l'APK, la version et les assets du dépôt ;
#    `check` refuse un ensemble incohérent (version d'APK, taille, bundle).
js_runner=$(command -v node || true)
if [ -z "$js_runner" ]; then
  bun_bin=$(command -v bun || true)
  if [ -z "$bun_bin" ] && [ -n "${FREEBUFF_BUN:-}" ] && [ -x "${FREEBUFF_BUN}" ]; then
    bun_bin=$FREEBUFF_BUN
  fi
  [ -n "$bun_bin" ] || die "ni node ni bun pour lancer scripts/deploy-stamp.mjs"
  js_runner=$bun_bin
fi
"$js_runner" scripts/deploy-stamp.mjs write
"$js_runner" scripts/deploy-stamp.mjs check --quiet

# 4. Ce qui part vraiment : l'APK du dépôt est l'artefact vérifié plus haut.
[ "$(sha256sum public/Ardoise.apk | cut -d' ' -f1)" = "$apk_sum" ] ||
  die "public/Ardoise.apk ne porte pas l'empreinte de la release"

echo "[align] dépôt aligné : public/Ardoise.apk, PUBLICATION.md et deploy/ annoncent $apk_sum"
git diff --stat -- public/Ardoise.apk PUBLICATION.md deploy/build-info.json \
  deploy/assets/build-info.json 2>/dev/null || true
