#!/usr/bin/env bash
# Vérifie APRÈS chaque déploiement que le site public sert bien le build du
# dépôt — la panne qui a motivé ce script : la 1.6.12 était publiée, la page
# servait encore le bundle de la 1.6.9.
#
# Cinq contrôles, tous sur le site réel :
#   1. la page référence un bundle JS existant, qui annonce la version du dépôt ;
#   2. /version.json annonce la même version et le même versionCode que Gradle ;
#   3. /version.json annonce l'empreinte et la taille de public/Ardoise.apk ;
#   4. /build-info.json servi est identique à deploy/build-info.json : un
#      déploiement parti d'une copie périmée ne peut pas passer inaperçu ;
#   5. l'APK téléchargé porte exactement l'empreinte publiée.
#
# Usage : bash scripts/verify-site.sh [url]   (défaut : https://ardoise.freebuff.page)
# Réglages : VERIFY_ATTEMPTS (5) et VERIFY_DELAY secondes (10).
set -euo pipefail

repo=$(cd "$(dirname "$0")/.." && pwd)
cd "$repo"

site=${1:-https://ardoise.freebuff.page}
attempts=${VERIFY_ATTEMPTS:-5}
delay=${VERIFY_DELAY:-10}
stamp_file=deploy/build-info.json

[ -f "$stamp_file" ] || {
  echo "::error::$stamp_file absent : lancez scripts/deploy-site.sh" >&2
  exit 1
}

compact() { tr -d '[:space:]'; }
read_stamp() { grep -o "\"$1\": *$2" "$stamp_file" | head -1 | sed "s/^\"$1\": *//"; }

version=$(read_stamp version '"[^"]*"' | tr -d '"')
codename=$(read_stamp codename '"[^"]*"' | tr -d '"')
code=$(read_stamp versionCode '[0-9]*')
bundle_expected=$(read_stamp bundle '"[^"]*"' | tr -d '"')
apk_sha=$(read_stamp sha256 '"[0-9a-f]\{64\}"' | tr -d '"')
apk_size=$(read_stamp size '[0-9]*')

[ -n "$version" ] && [ -n "$codename" ] && [ -n "$code" ] &&
  [ -n "$bundle_expected" ] && [ -n "$apk_sha" ] && [ -n "$apk_size" ] || {
  echo "::error::$stamp_file incomplet : relancez scripts/deploy-site.sh" >&2
  exit 1
}

echo "[verify] $site doit annoncer $version « $codename » (versionCode $code)"
echo "[verify] APK attendu : $apk_size octets, sha256 $apk_sha"

last=""
check() {
  local html served_bundle js manifest manifest_compact served got file
  html=$(curl -fsS --max-time 10 -H 'cache-control: no-cache' "$site/") || {
    last="page d'accueil injoignable"
    return 1
  }
  served_bundle=$(printf '%s' "$html" | grep -o 'index-[A-Za-z0-9_-]*\.js' | head -1)
  if [ -z "$served_bundle" ]; then
    last="la page ne référence aucun bundle JS"
    return 1
  fi
  js=$(curl -fsS --max-time 20 -H 'cache-control: no-cache' "$site/assets/$served_bundle") || {
    last="$served_bundle injoignable ($site/assets/$served_bundle)"
    return 1
  }
  case "$js" in
    *"\"$version\""*"\"$codename\""*) ;;
    *)
      last="la page sert $served_bundle, qui n'annonce pas $version « $codename »"
      return 1
      ;;
  esac

  manifest=$(curl -fsS --max-time 10 -H 'cache-control: no-cache' "$site/version.json") || {
    last="/version.json injoignable"
    return 1
  }
  manifest_compact=$(printf '%s' "$manifest" | compact)
  case "$manifest_compact" in
    *"\"versionName\":\"$version\""*) ;;
    *)
      last="/version.json n'annonce pas versionName $version"
      return 1
      ;;
  esac
  case "$manifest_compact" in
    *"\"versionCode\":$code"*) ;;
    *)
      last="/version.json n'annonce pas versionCode $code"
      return 1
      ;;
  esac
  case "$manifest_compact" in
    *"\"sha256\":\"$apk_sha\""*) ;;
    *)
      last="/version.json n'annonce pas l'empreinte de public/Ardoise.apk ($apk_sha)"
      return 1
      ;;
  esac
  case "$manifest_compact" in
    *"\"size\":$apk_size"*) ;;
    *)
      last="/version.json n'annonce pas $apk_size octets"
      return 1
      ;;
  esac

  served=$(curl -fsS --max-time 10 -H 'cache-control: no-cache' "$site/build-info.json") || {
    last="/build-info.json injoignable : le déploiement ne vient pas de deploy/"
    return 1
  }
  if [ "$(printf '%s' "$served" | compact)" != "$(compact <"$stamp_file")" ]; then
    last="le /build-info.json servi ne correspond pas à $stamp_file : copie de deploy/ périmée ou partielle"
    return 1
  fi

  file=$(mktemp)
  if ! curl -fsS --max-time 120 -o "$file" "$site/Ardoise.apk"; then
    rm -f "$file"
    last="APK injoignable"
    return 1
  fi
  got=$(sha256sum "$file" | cut -d' ' -f1)
  rm -f "$file"
  if [ "$got" != "$apk_sha" ]; then
    last="l'APK servi a l'empreinte $got, pas $apk_sha"
    return 1
  fi

  echo "[verify] OK : $site sert $served_bundle avec $version « $codename » ; /version.json et l'APK ($apk_sha) concordent"
  return 0
}

for attempt in $(seq 1 "$attempts"); do
  if check; then
    exit 0
  fi
  echo "[verify] tentative $attempt/$attempts : $last"
  [ "$attempt" -lt "$attempts" ] && sleep "$delay"
done

echo "::error::le déploiement n'est pas visible : $last" >&2
echo "Attendu : $version « $codename », versionCode $code, APK $apk_sha. Un cache de bord ou un deploy/ périmé en est la cause habituelle." >&2
exit 1
