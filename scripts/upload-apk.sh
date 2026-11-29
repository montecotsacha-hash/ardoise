#!/usr/bin/env bash
# Dépose public/Ardoise.apk dans le bucket R2 du site, puis vérifie que
# /version.json annonce exactement ce binaire.
#
# Le Worker recalcule lui-même le SHA-256 de ce qu'il reçoit : ce script contrôle
# ensuite que le manifeste public porte l'empreinte, la taille et le versionCode
# du fichier local. Un APK différent de celui de deploy/build-info.json est
# refusé avant l'envoi — le site ne peut donc pas servir un autre binaire que
# celui dont le dépôt et la release publient l'empreinte.
#
# Usage : scripts/upload-apk.sh [url]   (défaut : https://ardoise.freebuff.page)
# Jeton : SITE_UPLOAD_TOKEN, sinon .site-upload-token (hors git).
set -euo pipefail

repo=$(cd "$(dirname "$0")/.." && pwd)
cd "$repo"

site=${1:-https://ardoise.freebuff.page}
token=${SITE_UPLOAD_TOKEN:-}
if [ -z "$token" ] && [ -f .site-upload-token ]; then
  token=$(tr -d '[:space:]' < .site-upload-token)
fi
[ -n "$token" ] || {
  echo "::error::jeton d'upload absent (SITE_UPLOAD_TOKEN ou .site-upload-token)" >&2
  exit 1
}

read_field() { sed -n "s/^export const $1 = \"\(.*\)\";/\1/p" src/version.ts; }
version=$(read_field VERSION)
code=$(sed -n 's/^ *versionCode = \([0-9]*\)$/\1/p' android/app/build.gradle.kts | head -1)
apk=public/Ardoise.apk

[ -n "$version" ] && [ -n "$code" ] || {
  echo "::error::version illisible dans src/version.ts / android/app/build.gradle.kts" >&2
  exit 1
}
[ -f "$apk" ] || {
  echo "::error::$apk absent" >&2
  exit 1
}

sha=$(sha256sum "$apk" | cut -d' ' -f1)
size=$(wc -c <"$apk" | tr -d ' ')
stamped=$(grep -o '"sha256": *"[0-9a-f]\{64\}"' deploy/build-info.json |
  grep -o '[0-9a-f]\{64\}' | head -1)
[ "$sha" = "$stamped" ] || {
  echo "::error::$apk ($sha) n'est pas le binaire de deploy/build-info.json (${stamped:-absent}) : relancez scripts/deploy-site.sh" >&2
  exit 1
}

echo "[apk] envoi de $apk ($size octets, sha256 $sha) vers $site"
response=$(curl -fsS -X PUT \
  -H "Authorization: Bearer $token" \
  --data-binary @"$apk" \
  "$site/api/apk?name=Ardoise.apk&versionName=$version&versionCode=$code") || {
  # 403 = le jeton présenté n'est pas celui du site. En CI c'est presque
  # toujours SITE_UPLOAD_TOKEN qui a été saisi avec une valeur approchante
  # (guillemets, espace, ancien jeton) : le dire évite de chercher une panne.
  echo "::error::envoi refusé par $site/api/apk (401/403 = jeton refusé : SITE_UPLOAD_TOKEN doit être exactement le contenu de .site-upload-token)" >&2
  exit 1
}
printf '%s\n' "$response"

manifest=$(curl -fsS -H 'cache-control: no-cache' "$site/version.json")
manifest_compact=$(printf '%s' "$manifest" | tr -d '[:space:]')
for expected in "\"versionName\":\"$version\"" "\"versionCode\":$code" \
  "\"size\":$size" "\"sha256\":\"$sha\""; do
  case "$manifest_compact" in
    *"$expected"*) ;;
    *)
      echo "::error::/version.json n'annonce pas $expected : $manifest" >&2
      exit 1
      ;;
  esac
done

echo "[apk] /version.json annonce $version (versionCode $code), $size octets, sha256 $sha"

# 4. L'empreinte du build part avec le binaire. Sans elle, /build-info.json
#    restait celui du dernier déploiement de la page : après chaque release, le
#    site semblait servir un deploy/ périmé jusqu'à un redéploiement manuel.
stamp=deploy/build-info.json
[ -f "$stamp" ] || {
  echo "::error::$stamp absent : relancez scripts/deploy-site.sh" >&2
  exit 1
}
compact() { tr -d '[:space:]'; }

echo "[apk] dépôt de l'empreinte de $stamp"
if stamp_response=$(curl -fsS -X PUT \
  -H "Authorization: Bearer $token" \
  -H 'content-type: application/json' \
  --data-binary @"$stamp" \
  "$site/api/build-info"); then
  printf '%s\n' "$stamp_response"
  served=$(curl -fsS -H 'cache-control: no-cache' "$site/build-info.json") || {
    echo "::error::/build-info.json injoignable après le dépôt" >&2
    exit 1
  }
  if [ "$(printf '%s' "$served" | compact)" != "$(compact <"$stamp")" ]; then
    echo "::error::/build-info.json servi ne correspond pas à $stamp" >&2
    exit 1
  fi
  echo "[apk] /build-info.json servi = $stamp"
else
  # Worker antérieur à /api/build-info : le site reste utilisable, l'empreinte
  # publique retombe sur l'asset du dernier déploiement.
  echo "::warning::$site/api/build-info absent : /build-info.json reste celui du dernier déploiement" >&2
fi
