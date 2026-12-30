#!/usr/bin/env python3
# Henter fartsgrenser fra OpenStreetMap (Overpass) for Oslo, Romerike og Østfold
# og lagrer dem kompakt til appen: app/src/main/assets/fartsgrenser.bin
# Format (big endian): "CVF1", int antNavn, navn (writeUTF), int antVeier,
#   per vei: byte fart, int navnNr, int antPunkt, deretter alle punkter: int lat*1e6, int lon*1e6
import json, struct, sys, urllib.request, urllib.parse, re, time, os, subprocess, socket

# bare IPv4 (GitHub-maskinene har ikke IPv6 ut)
_gai = socket.getaddrinfo
socket.getaddrinfo = lambda h, p, f=0, *a, **k: _gai(h, p, socket.AF_INET, *a, **k)

BBOX = (58.90, 9.40, 61.00, 12.30)   # sor, vest, nord, ost: Ostlandet (Oslo, Viken, Vestfold, sor i Innlandet)
Q = """[out:json][timeout:900][maxsize:2000000000];
way["highway"~"^(motorway|motorway_link|trunk|trunk_link|primary|primary_link|secondary|secondary_link|tertiary|tertiary_link|unclassified|residential|living_street)$"]["maxspeed"](%f,%f,%f,%f);
out tags geom;""" % BBOX
SERVERE = ["https://overpass-api.de/api/interpreter", "https://overpass.kumi.systems/api/interpreter",
           "https://maps.mail.ru/osm/tools/overpass/api/interpreter"]

def fart(t):
    t = (t or "").strip().upper()
    if t in ("NO:URBAN",): return 50
    if t in ("NO:RURAL",): return 80
    m = re.match(r"^(\d{2,3})$", t)
    if m:
        v = int(m.group(1))
        if 5 <= v <= 130: return v
    return 0

def hent():
    data = urllib.parse.urlencode({"data": Q}).encode()
    for url in SERVERE:
        for forsok in range(2):
            try:
                print("Henter fra", url, flush=True)
                req = urllib.request.Request(url, data=data, headers={"User-Agent": "Caravelle-app (privat bilprosjekt)"})
                with urllib.request.urlopen(req, timeout=1200) as r:
                    return json.loads(r.read().decode("utf-8"))
            except Exception as e:
                print("Feil:", e, flush=True); time.sleep(20)
    return None

VEITYPER = set("motorway motorway_link trunk trunk_link primary primary_link secondary secondary_link tertiary tertiary_link unclassified residential living_street".split())

def fra_pbf(pbf):
    """Geofabrik-uttrekk av Norge -> veier med fartsgrense i omraadet (krever osmium-tool)."""
    s, w, n, e = BBOX
    try:
        subprocess.run(["osmium", "extract", "-b", "%f,%f,%f,%f" % (w, s, e, n), pbf, "-o", "/tmp/omr.pbf", "--overwrite"], check=True)
        subprocess.run(["osmium", "tags-filter", "/tmp/omr.pbf", "w/maxspeed", "-o", "/tmp/ms.pbf", "--overwrite"], check=True)
        subprocess.run(["osmium", "export", "/tmp/ms.pbf", "-f", "geojsonseq", "--geometry-types=linestring", "-o", "/tmp/ms.geojsonseq", "--overwrite"], check=True)
    except Exception as ex:
        print("osmium feilet:", ex); return None
    ut = []
    with open("/tmp/ms.geojsonseq", encoding="utf-8") as f:
        for linje in f:
            linje = linje.strip().lstrip("\x1e")
            if not linje: continue
            try: o = json.loads(linje)
            except Exception: continue
            tg = o.get("properties", {}); geo = o.get("geometry", {})
            if tg.get("highway") not in VEITYPER or geo.get("type") != "LineString": continue
            ut.append((tg, [(la, lo) for lo, la in geo.get("coordinates", [])]))
    return ut

def fra_overpass():
    d = hent()
    if not d: return None
    ut = []
    for el in d.get("elements", []):
        if el.get("type") != "way" or "geometry" not in el: continue
        ut.append((el.get("tags", {}), [(p["lat"], p["lon"]) for p in el["geometry"] if p]))
    return ut

def main(ut, pbf=None):
    rader = fra_pbf(pbf) if pbf and os.path.exists(pbf) and os.path.getsize(pbf) > 1000000 else None
    if rader is None: rader = fra_overpass()
    if not rader: print("Fikk ikke fartsgrenser - appen bygges uten (manuell grense virker)"); return 0
    navn, nmap, veier = [], {}, []
    for tg, pts in rader:
        f = fart(tg.get("maxspeed"))
        if f <= 0: continue
        g = [(int(round(la * 1e6)), int(round(lo * 1e6))) for la, lo in pts]
        if len(g) < 2: continue
        n = tg.get("name") or tg.get("ref") or ""
        if n not in nmap: nmap[n] = len(navn); navn.append(n)
        veier.append((f, nmap[n], g))
    with open(ut, "wb") as o:
        o.write(b"CVF1"); o.write(struct.pack(">i", len(navn)))
        for n in navn:
            b = n.encode("utf-8")[:60000]; o.write(struct.pack(">H", len(b))); o.write(b)
        o.write(struct.pack(">i", len(veier)))
        for f, ni, g in veier: o.write(struct.pack(">bii", f, ni, len(g)))
        for f, ni, g in veier:
            for la, lo in g: o.write(struct.pack(">ii", la, lo))
    print("Lagret", len(veier), "veier og", sum(len(v[2]) for v in veier), "punkter i", ut)
    return 0

if __name__ == "__main__":
    sys.exit(main(sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else None))
