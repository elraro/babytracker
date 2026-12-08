#!/usr/bin/env python3
"""Turns the WHO Child Growth Standards "expanded tables" (z-scores, by day) into the
compact LMS file the app reads: android/app/src/main/assets/who_growth_lms.csv.

Run by hand when WHO publishes new tables; nothing in the build calls it. Usage:

    python3 convert.py DIR_WITH_THE_SIX_XLSX_FILES

The six files are linked from https://www.who.int/tools/child-growth-standards/standards
(weight-for-age, length/height-for-age, head-circumference-for-age; boys and girls):
wfa-{boys,girls}-zscore-expanded-tables.xlsx, lhfa-…, hcfa-…
Only the standard library is used (an .xlsx file is a zip of XML).
"""
import re
import sys
import zipfile
from pathlib import Path

OUT = Path(__file__).resolve().parents[2] / "android/app/src/main/assets/who_growth_lms.csv"
INDICATORS = {"wfa": "weight_kg", "lhfa": "length_cm", "hcfa": "head_cm"}
SEXES = {"boys": "male", "girls": "female"}
HEADER = """\
# WHO Child Growth Standards, LMS parameters by age in days (0-1856).
# Source: World Health Organization, https://www.who.int/tools/child-growth-standards
# (expanded z-score tables). Reproduced for non-commercial use with acknowledgement
# of WHO as the source; WHO's terms: https://www.who.int/about/policies/copyright-notice
# Converted by tools/who-growth/convert.py; values unchanged.
# Length/height-for-age is recumbent length up to day 730 and standing height after.
measure,sex,day,l,m,s
"""


def rows(path: Path):
    z = zipfile.ZipFile(path)
    shared = [re.sub(r"<[^>]+>", "", m) for m in re.findall(r"<si>(.*?)</si>", z.read("xl/sharedStrings.xml").decode(), re.S)]
    sheet = z.read("xl/worksheets/sheet1.xml").decode()
    for row in re.findall(r"<row [^>]*>(.*?)</row>", sheet, re.S):
        cells = []
        for attrs, value in re.findall(r"<c ([^>]*)>(?:<v>([^<]*)</v>)?</c>", row):
            cells.append(shared[int(value)] if 't="s"' in attrs else value)
        yield cells


def main(src: Path):
    out = [HEADER]
    for code, measure in INDICATORS.items():
        for file_sex, sex in SEXES.items():
            table = list(rows(src / f"{code}-{file_sex}-zscore-expanded-tables.xlsx"))
            header = table[0]
            assert header[:4] == ["Day", "L", "M", "S"], header
            for cells in table[1:]:
                day = int(cells[0])
                l, m, s = (repr(float(v)) for v in cells[1:4])
                out.append(f"{measure},{sex},{day},{l},{m},{s}\n")
            assert int(table[-1][0]) == 1856, table[-1][0]
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text("".join(out))
    print(f"wrote {OUT} ({sum(1 for _ in out) - 1} rows)")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
