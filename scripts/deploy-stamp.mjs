#!/usr/bin/env node
/**
 * Empreinte du dossier `deploy/` : la preuve que ce qui part est bien le build
 * courant, et que l'APK du site est celui dont le dépôt publie l'empreinte.
 *
 * Pourquoi : un worktree laissé sur un vieux commit a déjà servi une page en
 * 1.6.9 pendant que la 1.6.12 était publiée. Comparer le seul bundle à
 * `src/version.ts` ne suffisait pas : ni le nom du bundle, ni la liste des
 * fichiers, ni l'APK servi n'étaient confrontés aux sources.
 *
 *   node scripts/deploy-stamp.mjs write          écrit deploy/build-info.json
 *   node scripts/deploy-stamp.mjs check          refuse un deploy/ périmé
 *   node scripts/deploy-stamp.mjs check --dir X  vérifie une copie (worktree)
 *
 * L'empreinte ne contient ni commit ni horodatage : elle ne décrit que le
 * contenu (version, versionCode, bundle, liste des assets, APK). Elle est donc
 * stable d'un checkout à l'autre et ne salit pas le dépôt à chaque build.
 *
 * Les contenus des assets ne sont pas hachés : Vite met l'empreinte du contenu
 * dans chaque nom (`index-<hash>.js`), et un hachage octet par octet serait faux
 * dès que git réécrit les fins de ligne (CRLF sous Windows, LF sous Linux).
 */
import { createHash } from "node:crypto";
import {
  existsSync,
  readFileSync,
  readdirSync,
  writeFileSync,
} from "node:fs";
import { dirname, join, relative, resolve, sep } from "node:path";
import { fileURLToPath } from "node:url";

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const STAMP_NAME = "build-info.json";
const APK_REL = "public/Ardoise.apk";
const APK_NAME = "Ardoise.apk";
/** Fichiers du déploiement qui ne sont pas produits par `npm run build`. */
const REQUIRED = ["site.manifest.json", "worker.js"];

const sha256 = (data) => createHash("sha256").update(data).digest("hex");

function readVersion() {
  const source = readFileSync(join(REPO, "src/version.ts"), "utf8");
  const version = source.match(/VERSION = "([^"]+)"/)?.[1];
  const codename = source.match(/VERSION_CODENAME = "([^"]+)"/)?.[1];
  if (!version || !codename) {
    throw new Error("version illisible dans src/version.ts");
  }
  return { version, codename };
}

function readVersionCode() {
  const gradle = readFileSync(
    join(REPO, "android/app/build.gradle.kts"),
    "utf8",
  );
  const code = Number(gradle.match(/versionCode\s*=\s*(\d+)/)?.[1]);
  if (!Number.isInteger(code) || code < 1) {
    throw new Error("versionCode illisible dans android/app/build.gradle.kts");
  }
  return code;
}

/** Chemins relatifs POSIX, triés, sans l'empreinte elle-même. */
function listFiles(dir) {
  const found = [];
  const walk = (current) => {
    for (const entry of readdirSync(current, { withFileTypes: true })) {
      const full = join(current, entry.name);
      if (entry.isDirectory()) walk(full);
      else if (entry.name !== STAMP_NAME) {
        found.push(relative(dir, full).split(sep).join("/"));
      }
    }
  };
  walk(dir);
  return found.sort();
}

function readBundle(assetsDir) {
  const html = readFileSync(join(assetsDir, "index.html"), "utf8");
  const bundle = html.match(/index-[A-Za-z0-9_-]+\.js/)?.[0];
  if (!bundle) {
    throw new Error("deploy/assets/index.html ne référence aucun bundle JS");
  }
  return bundle;
}

/** Empreinte attendue d'après les sources, comparée à `deploy/build-info.json`. */
function expectedStamp(assetsDir) {
  if (!existsSync(join(assetsDir, "index.html"))) {
    throw new Error(`${assetsDir}/index.html absent : le site n'est pas construit`);
  }
  const { version, codename } = readVersion();
  const versionCode = readVersionCode();
  const files = listFiles(assetsDir);
  const bundle = readBundle(assetsDir);

  const bundlePath = join(assetsDir, "assets", bundle);
  if (!existsSync(bundlePath)) {
    throw new Error(`${bundle} référencé par la page mais absent des assets`);
  }
  const js = readFileSync(bundlePath, "utf8");
  if (!js.includes(`"${version}"`) || !js.includes(`"${codename}"`)) {
    throw new Error(
      `${bundle} n'annonce pas ${version} « ${codename} » : build périmé`,
    );
  }

  const apkPath = join(REPO, APK_REL);
  if (!existsSync(apkPath)) {
    throw new Error(`${APK_REL} absent : le site n'aurait aucun APK à servir`);
  }
  const apk = readFileSync(apkPath);

  return {
    version,
    codename,
    versionCode,
    bundle,
    assetCount: files.length,
    assetsSha256: sha256(files.join("\n")),
    apk: {
      name: APK_NAME,
      versionName: version,
      versionCode,
      size: apk.length,
      sha256: sha256(apk),
    },
  };
}

function write(quiet) {
  const deployDir = join(REPO, "deploy");
  const assetsDir = join(deployDir, "assets");
  if (existsSync(join(assetsDir, APK_NAME))) {
    throw new Error(
      `deploy/assets contient ${APK_NAME} : l'APK est servi depuis R2, pas depuis les assets`,
    );
  }

  const stamp = expectedStamp(assetsDir);
  const json = `${JSON.stringify(stamp, null, 2)}\n`;
  writeFileSync(join(deployDir, STAMP_NAME), json);
  // Servi publiquement à /build-info.json : verify-site.sh compare la copie en
  // ligne à celle-ci, ce qui révèle un déploiement parti d'un deploy/ périmé.
  writeFileSync(join(assetsDir, STAMP_NAME), json);

  if (!quiet) {
    console.log(
      `[deploy] empreinte écrite : ${stamp.version} « ${stamp.codename} » (versionCode ${stamp.versionCode}), ${stamp.bundle}`,
    );
    console.log(
      `[deploy] APK ${stamp.apk.size} octets, sha256 ${stamp.apk.sha256}`,
    );
  }
}

function check(deployDir, quiet) {
  const assetsDir = join(deployDir, "assets");
  const problems = [];

  let want = null;
  try {
    want = expectedStamp(assetsDir);
  } catch (error) {
    problems.push(error.message);
  }

  for (const name of REQUIRED) {
    if (!existsSync(join(deployDir, name))) {
      problems.push(`${name} absent de ${deployDir}`);
    }
  }

  const stampPath = join(deployDir, STAMP_NAME);
  let stamp = null;
  if (!existsSync(stampPath)) {
    problems.push(
      `empreinte absente (${stampPath}) : ce dossier n'a pas été produit par scripts/deploy-site.sh`,
    );
  } else {
    try {
      stamp = JSON.parse(readFileSync(stampPath, "utf8"));
    } catch (error) {
      problems.push(`empreinte illisible (${stampPath}) : ${error.message}`);
    }
  }

  if (stamp && want) {
    const same = (label, actual, expected) => {
      if (actual !== expected) {
        problems.push(
          `${label} : empreinte « ${actual ?? "absente"} », sources « ${expected} »`,
        );
      }
    };
    same("version", stamp.version, want.version);
    same("nom de version", stamp.codename, want.codename);
    same("versionCode", stamp.versionCode, want.versionCode);
    same("bundle", stamp.bundle, want.bundle);
    same("nombre d'assets", stamp.assetCount, want.assetCount);
    same("liste des assets", stamp.assetsSha256, want.assetsSha256);
    if (!stamp.apk || typeof stamp.apk !== "object") {
      problems.push("empreinte sans bloc apk");
    } else {
      same("versionName de l'APK", stamp.apk.versionName, want.apk.versionName);
      same("versionCode de l'APK", stamp.apk.versionCode, want.apk.versionCode);
      same("taille de l'APK", stamp.apk.size, want.apk.size);
      same("empreinte de l'APK", stamp.apk.sha256, want.apk.sha256);
    }
  }

  if (existsSync(join(assetsDir, APK_NAME))) {
    problems.push(
      `deploy/assets contient ${APK_NAME} : l'APK doit venir de R2, pas des assets`,
    );
  }

  if (problems.length > 0) {
    const detail = problems.map((problem) => `\n  - ${problem}`).join("");
    throw new Error(
      `copie de deploy/ périmée, déploiement refusé :${detail}\n` +
        "  → relancer scripts/deploy-site.sh (bun run deploy:site)",
    );
  }

  if (!quiet) {
    console.log(
      `[deploy] OK : ${deployDir} est le build de ${want.version} « ${want.codename} » (versionCode ${want.versionCode})`,
    );
    console.log(
      `[deploy] APK servi : ${want.apk.size} octets, sha256 ${want.apk.sha256}`,
    );
  }
}

function main() {
  const [command = "check", ...rest] = process.argv.slice(2);
  let dir = null;
  let quiet = false;

  for (let index = 0; index < rest.length; index += 1) {
    const arg = rest[index];
    if (arg === "--dir") {
      dir = rest[index + 1];
      index += 1;
      if (!dir) throw new Error("--dir attend un dossier");
    } else if (arg === "--quiet") {
      quiet = true;
    } else {
      throw new Error(`option inconnue : ${arg}`);
    }
  }

  if (command === "write") {
    write(quiet);
  } else if (command === "check") {
    check(dir ? resolve(dir) : join(REPO, "deploy"), quiet);
  } else {
    throw new Error(`commande inconnue : ${command} (attendu write ou check)`);
  }
}

try {
  main();
} catch (error) {
  console.error(`::error::${error.message}`);
  process.exit(1);
}
