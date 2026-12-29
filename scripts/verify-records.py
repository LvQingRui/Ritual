#!/usr/bin/env python3
"""Read-only, local comparison of full CSV exports taken before and after an in-place upgrade."""
import argparse
import csv
from pathlib import Path

LEGACY = "记录编号,日期,时间,时区偏移,时间戳(毫秒)".split(",")
FULL = LEGACY + ["记录类型", "关联编号", "唯一编号"]


def load(path):
    with path.open(encoding="utf-8-sig", newline="") as source:
        rows = csv.reader(source)
        header = next(rows, [])
        if header not in (LEGACY, FULL):
            raise ValueError("无法识别表头，请使用原始 CSV。")
        records = {}
        for row in rows:
            if not row:
                continue
            if len(row) != len(header) or not row[0].isdecimal() or row[0] in records:
                raise ValueError("列数错误或记录编号无效。")
            records[row[0]] = row
        return header, records


def main():
    parser = argparse.ArgumentParser(description="核对同一台设备覆盖升级前后的全部 CSV，不输出个人记录内容。")
    parser.add_argument("before", type=Path)
    parser.add_argument("after", type=Path)
    args = parser.parse_args()
    try:
        header, old = load(args.before)
        current, new = load(args.after)
    except (OSError, csv.Error, ValueError) as exc:
        parser.error(str(exc))
    if current != FULL:
        parser.error("升级后请导出新版的全部 CSV。")
    if not old:
        parser.error("升级前文件没有记录，无法核验。")

    missing = len(old.keys() - new.keys())
    changed = sum(
        old[key] != new[key][:len(header)] or (header == LEGACY and new[key][5] != "排便")
        for key in old.keys() & new.keys()
    )
    if missing or changed:
        raise SystemExit(f"发现缺少 {missing} 条、字段变化 {changed} 条。请核对文件范围和升级后是否编辑过记录。")
    print(f"核对通过。原有 {len(old)} 条记录的 {len(header)} 个字段全部一致，另有 {len(new)-len(old)} 条新记录。")


if __name__ == "__main__":
    main()
