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
        ("livestream", "Электроника · Livestream"),
        ("housebomb-fn", "Электроника · Housebomb Fn"),
        ("limp-bizkit-radio", "Nu Metal · Limp Bizkit Radio"),
        ("korn-radio", "Nu Metal · Korn Radio"),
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
    dependencies = [("workouts", "0025_workout_pulse")]
    # Never delete a pre-existing station on rollback.
    operations = [migrations.RunPython(add_radio_streams, migrations.RunPython.noop)]
