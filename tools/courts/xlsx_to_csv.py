#!/usr/bin/env python3
"""Converts the owner's workbook of Kuwait courts and judicial circuits into the CSV the LawDesk import reads.

Usage: xlsx_to_csv.py WORKBOOK.xlsx OUTPUT.csv   (needs openpyxl; run it privately, the dataset is not committed)

Every worksheet is read from row 3 (row 1 is the title, row 2 the header). Values are copied as written: nothing is
corrected, translated or guessed, and an empty cell stays empty. Columns, in the order of the workbook: م, نوع الدائرة,
رقم الدائرة, اسم الدائرة, المحافظة / الموقع, المقر والقاعة, أيام الانعقاد, التشكيل, عدد أعضاء الهيئة, ملاحظات.
The output records the worksheet name and the original row number of every record.
"""
import csv
import hashlib
import sys

import openpyxl

COLUMNS = ["source_sheet", "source_row", "seq", "circuit_type", "circuit_number", "name_ar", "location", "venue_hall",
           "sitting_days", "formation", "member_count", "notes"]
EXPECTED_HEADER = ["م", "نوع الدائرة", "رقم الدائرة", "اسم الدائرة", "المحافظة / الموقع", "المقر والقاعة",
                   "أيام الانعقاد", "التشكيل", "عدد أعضاء الهيئة", "ملاحظات"]


def cell(value):
    if value is None:
        return ""
    if isinstance(value, float) and value.is_integer():
        return str(int(value))
    return str(value).strip()


def main(source, target):
    workbook = openpyxl.load_workbook(source, read_only=True, data_only=True)
    counts = {}
    with open(target, "w", newline="", encoding="utf-8") as out:
        writer = csv.writer(out, lineterminator="\n")
        writer.writerow(COLUMNS)
        for sheet in workbook:
            rows = list(sheet.iter_rows(values_only=True))
            header = [cell(v) for v in rows[1][:10]]
            if header != EXPECTED_HEADER:
                sys.exit(f"unexpected header in worksheet {sheet.title!r}: {header}")
            counts[sheet.title] = 0
            for number, row in enumerate(rows, start=1):
                if number < 3 or all(v is None for v in row):
                    continue
                writer.writerow([sheet.title, number] + [cell(v) for v in row[:10]])
                counts[sheet.title] += 1
    digest = hashlib.sha256(open(target, "rb").read()).hexdigest()
    print(counts, "total", sum(counts.values()), "sha256", digest)


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
