# Egne rettelser av fartsgrenser der OpenStreetMap er feil.
# Hver linje: (veinavn, min_lat, maks_lat, min_lon, maks_lon, gammel_grense eller None, ny_grense)
import struct, sys
RETTELSER = [
    # Fetveien er 60 fra rundkjoeringa paa Fjellsrud gjennom hele Gansdalen til Enebakkneset (Joar, 30.12.2026)
    ("Fetveien", 59.760, 59.915, 11.17, 11.30, 50, 60),
]
def main(fil):
    d = bytearray(open(fil, 'rb').read()); p = 4
    def ri():
        nonlocal p; v = struct.unpack('>i', d[p:p+4])[0]; p += 4; return v
    nn = ri(); navn = []
    for i in range(nn):
        l = struct.unpack('>H', d[p:p+2])[0]; p += 2; navn.append(d[p:p+l].decode('utf8', 'replace')); p += l
    nw = ri(); W = []
    for i in range(nw):
        fp = p; p += 1; n = ri(); a = ri(); W.append((fp, n, a))
    endret = 0
    for fp, n, a in W:
        pts = [(ri()/1e6, ri()/1e6) for _ in range(a)]
        for vn, la0, la1, lo0, lo1, gml, ny in RETTELSER:
            if navn[n] != vn or (gml is not None and d[fp] != gml): continue
            if all(la0 <= la <= la1 and lo0 <= lo <= lo1 for la, lo in pts):
                d[fp] = ny; endret += 1
    open(fil, 'wb').write(d)
    print("Rettelser: endret", endret, "veistykker")
main(sys.argv[1])
