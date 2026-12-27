from django.db import migrations


# Station metadata: https://api.laut.fm/station/<channel>
RADIO_STREAMS = tuple(
    {
        "title": title,
        "artist": "laut.fm",
        "album": "Радио · Тренировка",
        "stream_category": "workout",
        "stream_url": f"https://{channel}.stream.laut.fm/{channel}",
    }
    for channel, title in (
        ("hiphop-forever", "Хип-хоп · Hiphop Forever"),
        ("oldschool-hiphop", "Хип-хоп · Oldschool HipHop"),
        ("eminem-radio", "Хип-хоп · Eminem Radio"),
        ("baby-keem-radio", "Хип-хоп · Baby Keem Radio"),
    )
)


def add_radio_streams(apps, schema_editor):
    track_model = apps.get_model("workouts", "WorkoutMusicTrack")
    for station in RADIO_STREAMS:
        track_model.objects.using(schema_editor.connection.alias).get_or_create(
            owner_id=None,
            stream_url=station["stream_url"],
            defaults={**station, "file": None, "is_active": True},
        )


class Migration(migrations.Migration):
    dependencies = [("workouts", "0026_radio_genres")]
    # Never delete a pre-existing station on rollback.
    operations = [migrations.RunPython(add_radio_streams, migrations.RunPython.noop)]