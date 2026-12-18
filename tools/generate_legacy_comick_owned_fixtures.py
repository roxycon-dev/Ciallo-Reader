import hashlib, json
from pathlib import Path

assets = Path("app/src/androidTest/assets")
base = (assets / "catalog-304-public.json").read_text(encoding="utf-8")
for revision, color in [(71, "blue"), (72, "green"), (73, "green")]:
    d = json.loads(base)
    d.update(revision=revision, schema=2, minEngine=2, maxEngine=2)
    target = [e for e in d["sources"] if e["id"] == "js_comick"]
    assert len(target) == 1 and len(d["sources"]) == 38
    e = target[0]
    p = f"/fixture/{color}"
    e["nativeComic"] = {
        "searchPath": p+"/search", "searchKey": "term" if color == "green" else "q",
        "searchDocumentId": f"search-{color}",
        "detailPath": p+"/detail/{book}", "detailDocumentId": f"detail-{color}",
        "catalogPath": p+"/chapters/{book}", "catalogRowsKey": f"chapters_{color}",
        "pagesPath": p+"/read/{book}/{chapter}", "pagesDocumentId": f"reader-{color}",
        "pagesRowsKey": f"pages_{color}", "discoverPath": p+"/updates",
        "discoverDocumentId": f"updates-{color}", "discoverRowsKey": f"updates_{color}",
    }
    if revision == 73:
        e["availability"] = "paused"
    data = (json.dumps(d, sort_keys=True, ensure_ascii=False, separators=(",", ":"))+"\n").encode()
    name = assets / f"catalog-v2-legacy-comick-owned-{revision}.json"
    name.write_bytes(data)
    print(hashlib.sha256(data).hexdigest(), name)
