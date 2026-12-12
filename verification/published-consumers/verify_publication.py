"""Inspect a file Maven repository without Gradle substitution or network access."""
import argparse
import hashlib
import json
from pathlib import Path
from xml.etree import ElementTree
from zipfile import BadZipFile, ZipFile


TARGETS = {
    "maps-kt-charts-core": ("jvm", "js", "wasm-js"),
    "maps-kt-charts": ("jvm", "wasm-js"),
    "maps-kt-charts-compose-facade": ("jvm", "wasm-js"),
    "maps-kt-charts-plotly": ("jvm", "js"),
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def inspect(repo, version, root, target, expect_empty_resources=False):
    module = f"{root}-{target}" if target else root
    directory = repo / "space/kscience" / module / version
    prefix = directory / f"{module}-{version}"
    pom = ElementTree.parse(str(prefix) + ".pom").getroot()
    gav = [pom.findtext("{*}" + tag) for tag in ("groupId", "artifactId", "version")]
    require(gav == ["space.kscience", module, version], f"unexpected POM: {gav}")
    metadata = json.loads(Path(str(prefix) + ".module").read_bytes())
    component = metadata["component"]
    require([component[k] for k in ("group", "module", "version")] ==
            ["space.kscience", root, version], f"unexpected owner: {component}")

    redirects, files = set(), {}
    for variant in metadata["variants"]:
        if redirect := variant.get("available-at"):
            destination = redirect["module"]
            expected = repo / "space/kscience" / destination / version / f"{destination}-{version}.module"
            require(redirect["version"] == version and redirect["group"] == "space.kscience" and
                    (directory / redirect["url"]).resolve() == expected.resolve() and expected.is_file(),
                    f"missing or incorrect redirect: {destination}")
            redirects.add(destination)
        for item in variant.get("files", []):
            path = directory / item["url"]
            require(path.resolve().parent == directory.resolve(), f"invalid file path: {path}")
            digest = hashlib.sha256(path.read_bytes()).hexdigest()
            require(item["size"] == path.stat().st_size and item["sha256"] == digest,
                    f"size or digest mismatch: {path.name}")
            files[path.name] = digest
    if not target:
        require(redirects == {f"{root}-{t}" for t in TARGETS[root]}, f"target mismatch: {redirects}")

    primary = prefix.name + (".klib" if target in ("js", "wasm-js") else ".jar")
    require(primary in files, f"primary binary not declared: {primary}")
    sidecar = None
    result = {"scm": pom.findtext("{*}scm/{*}url"), "files": files}
    if target and root in ("maps-kt-charts-core", "maps-kt-charts-plotly"):
        classifier = "wasmJs" if target == "wasm-js" else target
        sidecar = f"{prefix.name}-resources-{classifier}.zip"
        declared = [item["url"] for variant in metadata["variants"]
                    if variant["name"] == classifier + "ProducedResources" for item in variant.get("files", [])]
        require(declared == [sidecar], f"resource variant must declare {sidecar}: {declared}")
    for name in files:
        with ZipFile(directory / name) as archive:
            require(archive.testzip() is None, f"corrupt: {name}")
            if name == sidecar:
                result["resourceEntries"] = archive.namelist()
                require(not expect_empty_resources or not result["resourceEntries"],
                        f"expected empty resource archive: {name}: {result['resourceEntries']}")
            if name == primary:
                entries = archive.namelist()
                if not target:
                    require("META-INF/kotlin-project-structure-metadata.json" in entries, name)
                elif target == "jvm":
                    require(any(e.startswith("space/kscience/maps/charts/") and e.endswith(".class")
                                for e in entries), name)
                else:
                    require("default/manifest" in entries and "default/ir/bodies.knb" in entries, name)
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("repository", type=Path)
    parser.add_argument("--version", required=True)
    parser.add_argument("--expect-empty-resources", action="store_true",
                        help="Reject any entry in the five core/Plotly resource sidecars.")
    args = parser.parse_args()
    publications, errors = {}, {}
    for root, targets in TARGETS.items():
        for target in (None, *targets):
            name = f"{root}-{target}" if target else root
            try:
                publications[name] = inspect(args.repository, args.version, root, target, args.expect_empty_resources)
            except (OSError, ValueError, KeyError, ElementTree.ParseError, BadZipFile) as error:
                errors[name] = str(error)
    print(json.dumps({"version": args.version, "publications": publications, "errors": errors}, indent=2))
    raise SystemExit(bool(errors))
