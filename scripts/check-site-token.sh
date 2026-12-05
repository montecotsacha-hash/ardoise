#!/usr/bin/env bash
# Vérifie que le jeton d'upload est celui du site, sans rien publier.
#
# La CI l'appelle juste avant le dépôt de l'APK : un secret approchant (ancien
# jeton, guillemets, espace final) est signalé en une ligne, au lieu de faire
# échouer la publication après tous les autres contrôles.
#
# Usage : scripts/check-site-token.sh [url]   (défaut : https://ardoise.freebuff.page)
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

body=$(mktemp)
code=$(curl -sS -o "$body" -w '%{http_code}' \
  -H "Authorization: Bearer $token" \
  "$site/api/token-check" || echo 000)

case "$code" in
  200)
    echo "[jeton] OK : $site accepte ce jeton, le dépôt peut suivre"
    ;;
  403)
    echo "::error::jeton refusé par $site/api/token-check : SITE_UPLOAD_TOKEN n'est pas le jeton du site. Recopiez la valeur de .site-upload-token, sans guillemets ni retour à la ligne (le jeton présenté fait ${#token} caractères, celui du site en fait 64)." >&2
    rm -f "$body"
    exit 1
    ;;
  404)
    echo "::error::$site/api/token-check absent : site pas encore redéployé avec ce contrôle, ou mauvaise URL" >&2
    rm -f "$body"
    exit 1
    ;;
  503)
    echo "::error::$site n'a aucun jeton configuré (secret UPLOAD_TOKEN absent côté site)" >&2
    rm -f "$body"
    exit 1
    ;;
  000)
    echo "::error::contrôle impossible : $site injoignable" >&2
    rm -f "$body"
    exit 1
    ;;
  *)
    echo "::error::contrôle impossible : HTTP $code sur $site/api/token-check — $(tr -d '\n' < "$body" | head -c 200)" >&2
    rm -f "$body"
    exit 1
    ;;
esac

rm -f "$body"
