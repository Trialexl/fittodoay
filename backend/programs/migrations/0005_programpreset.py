from django.db import migrations, models


class Migration(migrations.Migration):
    dependencies = [
        ("programs", "0004_templateexercise_is_active"),
    ]

    operations = [
        migrations.CreateModel(
            name="ProgramPreset",
            fields=[
                (
                    "id",
                    models.BigAutoField(
                        auto_created=True,
                        primary_key=True,
                        serialize=False,
                        verbose_name="ID",
                    ),
                ),
                ("slug", models.SlugField(unique=True)),
                ("version", models.PositiveIntegerField(default=1, editable=False)),
                ("published", models.BooleanField(default=False)),
                ("content", models.JSONField()),
            ],
        ),
    ]
