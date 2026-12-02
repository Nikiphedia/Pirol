# T315: Systematische Reihenfolge von Ordnungen und Familien aus der IOC-Liste
# Quelle: IOC World Bird List v15.1 (worldbirdnames.org), Lizenz CC BY 4.0,
#   Gill, F, D Donsker, and P Rasmussen (Eds). 2025. doi 10.14344/IOC.ML.15.1
# Aufruf: python tools/build_family_order.py [master_ioc_list_v15.1.xlsx]
# Ausgabe: app/src/main/assets/species/ioc_family_order.json
# Die Reihenfolge der Zeilen in der xlsx ist die Systematik (Feldfuehrer-Reihenfolge).
import json
import sys
import openpyxl

src = sys.argv[1] if len(sys.argv) > 1 else r"D:\S\81402_AMSEL\master_ioc_list_v15.1.xlsx"
out = "app/src/main/assets/species/ioc_family_order.json"

wb = openpyxl.load_workbook(src, read_only=True)
ws = wb["Master"]
orders, families = [], []
for i, r in enumerate(ws.iter_rows(values_only=True)):
    if i < 4:
        continue
    order, family = r[2], r[3]
    if order:
        o = str(order).strip().capitalize()
        if o not in orders:
            orders.append(o)
    if family:
        f = str(family).strip().capitalize()
        if f not in families:
            families.append(f)

data = {
    "version": 1,
    "source": "IOC World Bird List v15.1 (CC BY 4.0), worldbirdnames.org",
    "orders": orders,
    "families": families,
}
with open(out, "w", encoding="utf-8", newline="\n") as fh:
    json.dump(data, fh, ensure_ascii=False, indent=1)
print(len(orders), "Ordnungen,", len(families), "Familien ->", out)
