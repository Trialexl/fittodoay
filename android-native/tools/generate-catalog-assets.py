#!/usr/bin/env python3
"""Generate the compact offline exercise catalog bundled into the APK.

Reads docs/exercises/exercises_ru_all.json (the full 873-item dataset) and
writes two deterministic assets:

- app/src/main/assets/catalog/exercises.json — one compact row per exercise in
  the same shape the ExerciseSerializer emits, minus per-step image payloads.
- app/src/main/assets/catalog/facets.json — the same facet structure the
  /api/exercises/facets/ endpoint returns, so the filter dialog works offline.

JPEG images are intentionally excluded: the full corpus is ~98.7 MB and stays
on the authenticated LocalMediaStore mirroring path instead.
"""

from __future__ import annotations

import json
import re
import sys
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "docs" / "exercises" / "exercises_ru_all.json"
TARGET_DIR = Path(__file__).resolve().parents[1] / "app" / "src" / "main" / "assets" / "catalog"


def normalize(value: str | None) -> str:
    return re.sub(r"[^a-zа-я0-9]+", " ", (value or "").casefold().replace("ё", "е")).strip()


def record(item: dict) -> dict:
    instructions = [step.strip() for step in item.get("инструкции") or item.get("instructions") or [] if step]
    primary = [name for name in (item.get("primaryMuscles_ru") or item.get("primaryMuscles") or []) if name]
    secondary = [name for name in (item.get("secondaryMuscles_ru") or item.get("secondaryMuscles") or []) if name]
    images = item.get("images") or []
    return {
        "id": item["id"],
        "name": item.get("наименование") or item.get("name") or "",
        "description": " ".join(instructions),
        "target_muscles": "/".join(primary + secondary),
        "english_name": item.get("name") or "",
        "difficulty": item.get("level_ru") or item.get("level") or "",
        "common_errors": "",
        "images": [{"order": index, "path": path} for index, path in enumerate(images)],
        "equipment": item.get("equipment_ru") or item.get("equipment") or "",
        "category": item.get("category_ru") or item.get("category") or "",
        # Canonical English facet values used by filters and custom exercises.
        "equipment_value": item.get("equipment") or "",
        "difficulty_value": item.get("level") or "",
        "category_value": item.get("category") or "",
        "primary_muscles": primary,
        "secondary_muscles": secondary,
        "has_weight": bool(item.get("has_weight")),
        "has_time": bool(item.get("has_time")),
        "default_weight": item.get("default_weight"),
        "default_time": item.get("default_time"),
        "default_reps": item.get("default_reps"),
        "default_sets": item.get("default_sets"),
        "default_rest": item.get("default_rest"),
        "rating": item.get("rating"),
    }


def facet(value_label_pairs):
    counts: dict[str, set[str]] = defaultdict(set)
    labels: dict[str, str] = {}
    for exercise_id, value, label in value_label_pairs:
        if not value:
            continue
        counts[value].add(exercise_id)
        labels[value] = label or value
    return [
        {"value": value, "label": labels[value], "count": len(ids)}
        for value, ids in sorted(counts.items(), key=lambda item: labels[item[0]].lower())
    ]


def main() -> int:
    source = json.loads(SOURCE.read_text(encoding="utf-8"))
    items = source if isinstance(source, list) else source.get("items", [])
    rows = [record(item) for item in items]
    rows.sort(key=lambda item: (normalize(item["name"]), item["id"]))

    catalog = {"total": len(rows), "items": rows}
    facets = {
        "total": len(rows),
        "equipment": facet(
            (row["id"], row["equipment_value"], row["equipment"]) for row in rows
        ),
        "difficulty": facet(
            (row["id"], row["difficulty_value"], row["difficulty"]) for row in rows
        ),
        "category": facet(
            (row["id"], row["category_value"], row["category"]) for row in rows
        ),
        "muscles": facet(
            (row["id"], muscle, muscle)
            for row in rows
            for muscle in row["primary_muscles"]
        ),
    }

    TARGET_DIR.mkdir(parents=True, exist_ok=True)
    (TARGET_DIR / "exercises.json").write_text(
        json.dumps(catalog, ensure_ascii=False, separators=(",", ":"), sort_keys=False) + "\n",
        encoding="utf-8",
    )
    (TARGET_DIR / "facets.json").write_text(
        json.dumps(facets, ensure_ascii=False, separators=(",", ":"), sort_keys=False) + "\n",
        encoding="utf-8",
    )
    print(f"wrote {len(rows)} exercises and facets to {TARGET_DIR}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
