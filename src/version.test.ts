import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";

import { VERSION, VERSION_CODENAME } from "./version";

const read = (path: string) =>
  readFileSync(new URL(`../${path}`, import.meta.url), "utf8");

const changelog = read("CHANGELOG.md");
const gradle = read("android/app/build.gradle.kts");
const readme = read("README.md");

/** Lignes du journal au format `- \`1.5.0\` — « Boussole » — …`. */
const entries = [...changelog.matchAll(/^- `([^`]+)` — « ([^»]+) »/gm)].map(
  (match) => ({ version: match[1], name: match[2] }),
);

describe("nommage des versions", () => {
  it("donne un nom à chaque version, sans jamais le réutiliser", () => {
    expect(entries.length).toBeGreaterThan(0);
    const names = entries.map((entry) => entry.name);
    expect(new Set(names).size).toBe(names.length);
    const versions = entries.map((entry) => entry.version);
    expect(new Set(versions).size).toBe(versions.length);
  });

  // La réserve promettait `Carré`, `Filigrane`, `Gabarit` et `Étrave`, déjà
  // donnés : c'est ainsi qu'un nom a pu être repris. Chaque nom proposé doit
  // être libre, et aucun ne doit apparaître deux fois.
  it("ne propose dans la réserve que des noms jamais donnés", () => {
    const reserve = (changelog.split("## Liste de réserve")[1] ?? "")
      .split("\n")
      .map((line) => /^- `([^`]+)`$/.exec(line.trim())?.[1])
      .filter((name) => name !== undefined);

    expect(reserve.length).toBeGreaterThan(0);
    expect(new Set(reserve).size).toBe(reserve.length);

    const used = new Set(entries.map((entry) => entry.name));
    expect(reserve.filter((name) => used.has(name))).toEqual([]);
  });

  it("garde le site, le journal et le build Android sur la même version", () => {
    expect(changelog).toContain(`- \`${VERSION}\` — « ${VERSION_CODENAME} »`);
    expect(gradle).toContain(`versionName = "${VERSION}"`);
  });

  // Le badge est écrit à la main dans le README : sans cette garde, il
  // annoncerait encore la version précédente après une publication.
  it("annonce la version publiée sur le badge du README", () => {
    const badge = readme.match(/img\.shields\.io\/badge\/version-([^-\s")]+)-/);
    expect(badge?.[1], "badge de version absent du README").toBeDefined();
    expect(badge?.[1]).toBe(VERSION);
  });
});
