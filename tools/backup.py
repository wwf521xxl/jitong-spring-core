#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""备份计件通：PostgreSQL 全量 dump + 照片目录 + 本地 CA 证书。

用法：
    python tools/backup.py --host 127.0.0.1 --db jitong --user jitong
    python tools/backup.py --dry-run            # 只打印将执行的动作
    python tools/backup.py --prune-only         # 只按 --keep 清理旧备份

需要本机有 pg_dump（PostgreSQL 客户端）。证书目录一定要备：丢了以后所有手机都要重装根证书。
"""

from __future__ import annotations

import argparse
import datetime
import os
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

PREFIX = "jitong"


def stamp() -> str:
    return datetime.datetime.now().strftime("%Y%m%d-%H%M%S")


def zip_dirs(base: Path, folders: list[str], target: Path, dry_run: bool) -> int:
    """把 base 下的若干子目录打进一个 zip，保留相对路径；返回文件数。"""
    files: list[Path] = []
    for folder in folders:
        source = base / folder
        if source.is_dir():
            files.extend(path for path in source.rglob("*") if path.is_file())
        else:
            print(f"[skip] 目录不存在：{source}")
    print(f"[zip ] {base} -> {target}（{len(files)} 个文件）")
    if dry_run or not files:
        return len(files)
    target.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(target, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        for path in files:
            archive.write(path, path.relative_to(base))
    return len(files)


def prune(out_dir: Path, keep: int, dry_run: bool) -> int:
    dumps = sorted(out_dir.glob(f"{PREFIX}-*.dump"), key=lambda item: item.name, reverse=True)
    removed = 0
    for old in dumps[keep:]:
        name = old.name[len(PREFIX) + 1 : -len(".dump")]
        for path in (old, out_dir / f"{PREFIX}-{name}-files.zip"):
            if path.exists():
                print(f"[prune] {path}")
                if not dry_run:
                    path.unlink()
        removed += 1
    return removed


def main() -> int:
    parser = argparse.ArgumentParser(description="备份 PostgreSQL + 照片 + 本地 CA")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", default="5432")
    parser.add_argument("--db", default="jitong")
    parser.add_argument("--user", default="jitong")
    parser.add_argument("--password", default=os.environ.get("PGPASSWORD", ""))
    parser.add_argument("--data-dir", default="springboot-core/data", help="包含 photos/ 与 certs/ 的目录")
    parser.add_argument("--out", default="backups")
    parser.add_argument("--keep", type=int, default=30, help="保留最近 N 份")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--prune-only", action="store_true")
    args = parser.parse_args()

    keep = max(1, args.keep)
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)

    if not args.prune_only:
        pg_dump = shutil.which("pg_dump")
        if pg_dump is None and not args.dry_run:
            print("[fail] 找不到 pg_dump；请安装 PostgreSQL 客户端，或把它加入 PATH", file=sys.stderr)
            return 2

        name = f"{PREFIX}-{stamp()}"
        dump = out_dir / f"{name}.dump"
        files_zip = out_dir / f"{name}-files.zip"
        command = [
            pg_dump or "pg_dump",
            "-h", args.host,
            "-p", str(args.port),
            "-U", args.user,
            "-d", args.db,
            "-Fc",
            "-f", str(dump),
        ]
        print("[dump]", " ".join(command))
        if not args.dry_run:
            env = dict(os.environ)
            if args.password:
                env["PGPASSWORD"] = args.password
            try:
                subprocess.run(command, check=True, env=env)
            except subprocess.CalledProcessError as exc:
                print(f"[fail] pg_dump 退出码 {exc.returncode}", file=sys.stderr)
                return 1

        zip_dirs(Path(args.data_dir), ["photos", "certs"], files_zip, args.dry_run)

    removed = prune(out_dir, keep, args.dry_run)
    print(f"[done] 保留最近 {keep} 份，清理 {removed} 份旧备份，目录：{out_dir.resolve()}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
