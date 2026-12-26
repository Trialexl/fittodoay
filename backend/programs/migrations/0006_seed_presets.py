import json
from pathlib import Path

from django.db import migrations


def seed(apps, schema_editor):
    presets = apps.get_model("programs", "ProgramPreset").objects.using(
        schema_editor.connection.alias
    )
    source = Path(__file__).resolve().parents[1] / "presets.json"
    for item in json.loads(source.read_text(encoding="utf-8"))["results"]:
        presets.create(
            slug=item.pop("slug"),
            version=item.pop("version"),
            published=True,
            content=item,
        )


class Migration(migrations.Migration):
    dependencies = [("programs", "0005_programpreset")]
    operations = [migrations.RunPython(seed, migrations.RunPython.noop)]
