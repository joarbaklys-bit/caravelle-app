#!/usr/bin/env python3
# Henter fartsgrenser fra OpenStreetMap (Overpass) for Oslo, Romerike og Østfold
# og lagrer dem kompakt til appen: app/src/main/assets/fartsgrenser.bin
# Format (big endian): "CVF1", int antNavn, navn (writeUTF), int antVeier,
#   per vei: byte fart, int navnNr, int antPunkt, deretter alle punkter: int lat*1e6, int lon*1e6
import json, struct, sys, urllib.request, urllib.parse, re, time

BBOX = (59.10, 10.30, 60.35, 11.80)   # sor, vest, nord, ost: Sarpsborg - Nannestad, Oslo - Bjorkelangen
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

def main(ut):
    d = hent()
    if not d: print("Fikk ikke fartsgrenser - appen bygges uten (manuell grense virker)"); return 0
    navn, nmap, veier = [], {}, []
    for el in d.get("elements", []):
        if el.get("type") != "way" or "geometry" not in el: continue
        tg = el.get("tags", {})
        f = fart(tg.get("maxspeed"))
        if f <= 0: continue
        g = [(int(round(p["lat"] * 1e6)), int(round(p["lon"] * 1e6))) for p in el["geometry"] if p]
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
    sys.exit(main(sys.argv[1]))
