"""
Download every public dataset Organa trains on (skips files already present).

    python tools/fetch_data.py

NHANES files come from the US CDC (public domain). The international datasets come from the
UCI Machine Learning Repository (CC BY 4.0). Nothing here needs an account or an application.
"""

import pathlib
import urllib.request
import zipfile

ROOT = pathlib.Path(__file__).resolve().parents[1]
RAW = ROOT / "data" / "raw"

YEAR = dict(D=2005, E=2007, F=2009, G=2011, H=2013, I=2015, J=2017, L=2021, P=2017)

NHANES = {
    # fatty liver + liver scarring: FibroScan, 2017-Mar 2020 (P) and 2021-2023 (L)
    "P": ["LUX", "DEMO", "BIOPRO", "CBC", "GHB", "HDL", "BMX", "DIQ", "ALQ", "BPQ", "BPXO", "MCQ", "SMQ", "TCHOL", "TRIGLY", "HSCRP"],
    "L": ["LUX", "DEMO", "BIOPRO", "CBC", "GHB", "HDL", "BMX", "DIQ"],
    # bones: hip DXA in 2005-10, 2013-14, 2017-18
    "D": ["DXXFEM", "DEMO", "BIOPRO", "BMX", "VID", "SMQ", "OSQ"],
    "E": ["DXXFEM", "DEMO", "BIOPRO", "BMX", "VID", "SMQ", "OSQ", "SPX", "CBC", "MCQ", "CRP"],
    "F": ["DXXFEM", "DEMO", "BIOPRO", "BMX", "VID", "SMQ", "OSQ", "SPX", "CBC", "MCQ", "CRP", "OHXPER", "DIQ", "GHB"],
    "G": ["DEMO", "SPX", "SMQ", "CBC", "BMX", "MCQ", "AUX", "AUQ", "DIQ", "GHB", "OHXPER", "BIOPRO"],
    "H": ["DXXFEM", "DEMO", "BIOPRO", "BMX", "VID", "SMQ", "OSQ", "MCQ", "GHB", "OHXPER", "DIQ", "CBC"],
    "I": ["AUX", "AUQ", "DEMO", "BIOPRO", "BMX", "SMQ", "DIQ", "GHB", "CBC"],
    "J": ["DXXFEM", "DEMO", "BIOPRO", "BMX", "VID", "SMQ", "OSQ", "MCQ", "GHB", "CBC", "HSCRP"],
}
# Next-best-test model: how ~40 routine lab values move together. Pools every adult in these
# cycles; panels missing from a cycle are simply treated as missing (EM handles it).
PANEL_EXTRA = {
    "P": ["FERTIN", "ALB_CR"],
    "L": ["ALB_CR", "FERTIN", "HSCRP", "BPXO", "TCHOL", "SMQ"],
    "J": ["ALB_CR", "FERTIN", "BPX", "HDL", "TCHOL", "DIQ"],
    "I": ["HDL", "TCHOL", "BPX", "ALB_CR", "FERTIN"],
    "H": ["HDL", "TCHOL", "BPX", "ALB_CR"],
    "G": ["HDL", "TCHOL", "BPX", "ALB_CR", "THYROD"],
    "F": ["HDL", "TCHOL", "BPX", "ALB_CR", "THYROD", "FERTIN"],
    "E": ["HDL", "TCHOL", "BPX", "ALB_CR", "THYROD", "FERTIN", "GHB", "DIQ"],
}
for _c in PANEL_EXTRA:  # fasting subsample: fasting glucose, fasting triglycerides and LDL
    PANEL_EXTRA[_c] = PANEL_EXTRA[_c] + ["GLU", "TRIGLY"]
for _c, _n in PANEL_EXTRA.items():
    NHANES[_c] = NHANES[_c] + [n for n in _n if n not in NHANES[_c]]

UCI = {  # folder: (url, why)
    "hcv": ("https://archive.ics.uci.edu/static/public/571/hcv+data.zip", "Germany: liver blood tests, donors vs hepatitis/fibrosis/cirrhosis"),
    "gallstone": ("https://archive.ics.uci.edu/static/public/1150/gallstone-1.zip", "Turkey: gallstone disease with routine bloods"),
}


def get(url, dest):
    if dest.exists() and dest.stat().st_size > 1000:
        return False
    dest.parent.mkdir(parents=True, exist_ok=True)
    req = urllib.request.Request(url, headers={"User-Agent": "organa-data-fetch"})
    data = urllib.request.urlopen(req, timeout=120).read()
    if data[:15].lower().startswith(b"<!doctype") or data[:6].lower() == b"<html>":
        raise RuntimeError(f"{url} returned a web page, not data")
    dest.write_bytes(data)
    return True


def main():
    for c, names in NHANES.items():
        for n in names:
            fn = f"P_{n}.xpt" if c == "P" else f"{n}_{c}.xpt"
            url = f"https://wwwn.cdc.gov/Nchs/Data/Nhanes/Public/{YEAR[c]}/DataFiles/{fn}"
            try:
                if get(url, RAW / "nhanes" / fn):
                    print("got", fn)
            except Exception as e:  # some components are missing in some cycles
                print("skip", fn, "-", e)
    for folder, (url, why) in UCI.items():
        z = RAW / folder / "data.zip"
        if get(url, z):
            print("got", folder, "-", why)
        with zipfile.ZipFile(z) as zf:
            zf.extractall(RAW / folder)


if __name__ == "__main__":
    main()
