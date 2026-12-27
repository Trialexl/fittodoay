from django.db import migrations


REDIRECT = "https://playerservices.streamtheworld.com/api/livestream-redirect/"
STATIONS = (
    ("Tomorrowland", "DJ-сеты · Tomorrowland One World Radio", REDIRECT + "OWR_INTERNATIONAL.mp3"),
    ("Tomorrowland", "Festival EDM · Tomorrowland Anthems", REDIRECT + "OWR_ANTHEMS.mp3"),
    ("Q-dance", "Hardstyle · Q-dance Radio", REDIRECT + "Q_DANCE.mp3"),
    ("Afterhours", "DJ-сеты · AH.FM", "https://eu.ah.fm/live"),
)


def replace_electronic_stations(apps, schema_editor):
    tracks = apps.get_model("workouts", "WorkoutMusicTrack").objects.using(
        schema_editor.connection.alias
    )
    # Retire only the unchanged system entries from 0026, preserving IDs and user uploads.
    for slug, name in (("livestream", "Livestream"), ("housebomb-fn", "Housebomb Fn")):
        tracks.filter(
            owner_id=None,
            artist="laut.fm",
            title=f"Электроника · {name}",
            stream_url=f"https://{slug}.stream.laut.fm/{slug}",
            stream_category="workout",
        ).update(is_active=False)
    for artist, title, url in STATIONS:
        tracks.get_or_create(
            owner_id=None,
            stream_url=url,
            defaults={
                "title": title,
                "artist": artist,
                "album": "Радио · Тренировка",
                "stream_category": "workout",
                "file": None,
                "is_active": True,
            },
        )


class Migration(migrations.Migration):
    dependencies = [("workouts", "0027_hip_hop_radio")]
    operations = [migrations.RunPython(replace_electronic_stations, migrations.RunPython.noop)]
