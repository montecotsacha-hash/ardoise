#!/usr/bin/env bash
# Prépare le site à déployer, TOUJOURS depuis le dépôt qui contient ce script.
#
# Pourquoi : un déploiement a déjà servi une page en 1.6.9 parce que l'outil de
# déploiement lisait une copie de travail (worktree) restée à un vieux commit.
# Ce script reconstruit `deploy/assets` à partir de `src/version.ts`, écrit
# `deploy/build-info.json` (version, versionCode, bundle, liste des assets,
# empreinte de l'APK), refuse un bundle qui ne porte pas la version courante,
# puis remplace la copie lue par l'outil de déploiement — et la compare
# octet par octet au build. Aucun fichier d'un ancien build ne survit.
#
# Usage :
#   bash scripts/deploy-site.sh                          # build + garde
#   bash scripts/deploy-site.sh --mirror-to <dossier>    # + copie du deploy/
#   bash scripts/deploy-site.sh --no-mirror              # sans copie
#   bash scripts/deploy-site.sh --check-only             # refuse un deploy/ périmé
#
# Sans option, la copie est faite automatiquement quand le script est lancé
# depuis un workspace Freebuff (`…/.freebuff/worktrees/…`), seul cas où l'outil
# de déploiement et le dépôt divergent.
set -euo pipefail

origin=$PWD
repo=$(cd "$(dirname "$0")/.." && pwd)
cd "$repo"

mirror=""
auto_mirror=1
check_only=0
while [ $# -gt 0 ]; do
  case "$1" in
    --mirror-to)
      mirror=${2:-}
      [ -n "$mirror" ] || { echo "--mirror-to attend un dossier" >&2; exit 2; }
      shift 2
      ;;
    --no-mirror)
      auto_mirror=0
      shift
      ;;
    --check-only)
      check_only=1
      shift
      ;;
    -h | --help)
      sed -n '2,24p' "$0"
      exit 0
      ;;
    *)
      echo "option inconnue : $1" >&2
      exit 2
      ;;
  esac
done

# Runtime JS : node quand il existe, sinon bun (le Desktop n'a que bun).
bun_bin=$(command -v bun || true)
if [ -z "$bun_bin" ] && [ -n "${FREEBUFF_BUN:-}" ] && [ -x "${FREEBUFF_BUN}" ]; then
  bun_bin=$FREEBUFF_BUN
fi
js_runner=$(command -v node || true)
if [ -z "$js_runner" ]; then
  if [ -n "$bun_bin" ]; then
    js_runner=$bun_bin
  else
    echo "::error::ni node ni bun pour lancer scripts/deploy-stamp.mjs" >&2
    exit 1
  fi
fi
stamp() { "$js_runner" scripts/deploy-stamp.mjs "$@"; }

# 0. Mode garde : ne construit rien, refuse simplement un deploy/ périmé.
if [ "$check_only" -eq 1 ]; then
  stamp check
  exit 0
fi

read_field() { sed -n "s/^export const $1 = \"\(.*\)\";/\1/p" src/version.ts; }
version=$(read_field VERSION)
codename=$(read_field VERSION_CODENAME)
[ -n "$version" ] && [ -n "$codename" ] || {
  echo "version illisible dans src/version.ts" >&2
  exit 1
}
label="$version « $codename »"
echo "[site] version du dépôt : $label (commit $(git rev-parse --short HEAD))"

# 1. Build du site, avec le gestionnaire présent sur la machine.
if [ -n "$bun_bin" ]; then
  "$bun_bin" run build
else
  npm run build
fi

# 2. `deploy/assets` = exactement ce build, sans l'APK (il est servi depuis R2).
rm -rf deploy/assets
cp -r dist deploy/assets
rm -f deploy/assets/Ardoise.apk deploy/assets/build-info.json deploy/build-info.json

# 3. Empreinte de build : elle confronte le bundle, la liste des assets et
#    l'APK de public/ aux sources. `write` échoue si le build est périmé.
stamp write

# 4. La copie lue par l'outil de déploiement doit être ce build, pas un ancien.
if [ -z "$mirror" ] && [ "$auto_mirror" -eq 1 ]; then
  case "$origin" in
    */.freebuff/worktrees/*) mirror=$origin ;;
  esac
fi
if [ -n "$mirror" ]; then
  target=$(cd "$mirror" 2>/dev/null && pwd) || {
    echo "::error::workspace introuvable : $mirror" >&2
    exit 1
  }
  if [ "$target" = "$repo" ]; then
    echo "[site] workspace = dépôt, aucune copie nécessaire"
  else
    # Remplacement complet : un fichier laissé par un ancien build ne peut pas
    # se glisser dans le déploiement.
    rm -rf "$target/deploy"
    cp -r deploy "$target/deploy"
    if ! diff -r deploy "$target/deploy" >/dev/null 2>&1; then
      echo "::error::la copie de $target/deploy diffère du build : déploiement annulé" >&2
      exit 1
    fi
    stamp check --dir "$target/deploy" --quiet
    echo "[site] deploy/ synchronisé dans $target (identique au build)"
  fi
fi

echo "[site] prêt : déployez deploy/site.manifest.json puis lancez scripts/verify-site.sh"
