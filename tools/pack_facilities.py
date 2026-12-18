"""Pack OpenStreetMap hospitals, clinics, doctors and labs in India into a small offline file for the app.
Data (c) OpenStreetMap contributors, ODbL 1.0. Fetched from the Overpass API with:
  nwr["amenity"~"^(hospital|clinic|doctors)$"] + nwr["healthcare"~"^(hospital|clinic|laboratory|doctor)$"] over India
    python tools/pack_facilities.py india_health.json android/app/src/main/assets/places.tsv.gz
Row: lat  lon  kind(H/C/D/L)  emergency(1/0)  name  phone  specialities  place"""
import gzip, json, re, sys
src, dst = sys.argv[1], sys.argv[2]
rows = set()
for e in json.load(open(src, encoding="utf-8")):
    t = e.get("tags", {})
    lat = e.get("lat") or e.get("center", {}).get("lat"); lon = e.get("lon") or e.get("center", {}).get("lon")
    name = (t.get("name:en") or t.get("name") or "").strip()
    if lat is None or not name: continue
    k = t.get("amenity") or t.get("healthcare") or ""
    kind = {"hospital": "H", "clinic": "C", "doctors": "D", "doctor": "D", "laboratory": "L"}.get(k)
    if not kind: continue
    em = "1" if t.get("emergency") == "yes" or t.get("healthcare:speciality", "").find("emergency") >= 0 else "0"
    phone = (t.get("phone") or t.get("contact:phone") or "").split(";")[0].strip()
    spec = t.get("healthcare:speciality", "").replace(";", ",")
    place = t.get("addr:city") or t.get("addr:district") or t.get("addr:suburb") or ""
    clean = lambda s: re.sub(r"[\t\n\r]+", " ", s)[:80]
    rows.add(f"{lat:.5f}\t{lon:.5f}\t{kind}\t{em}\t{clean(name)}\t{clean(phone)}\t{clean(spec)}\t{clean(place)}")
with gzip.open(dst, "wt", encoding="utf-8", compresslevel=9) as f:
    f.write("\n".join(sorted(rows)))
print(len(rows), "places")
