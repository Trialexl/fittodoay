import pytest
from django.contrib.auth import get_user_model
from rest_framework.test import APIClient


@pytest.mark.django_db
def test_workout_radio_lists_genres_in_station_titles():
    client = APIClient()
    client.force_authenticate(user=get_user_model().objects.create_user(email="radio@example.org"))
    response = client.get("/api/workouts/music/tracks/")
    assert response.status_code == 200
    titles = [item["title"] for item in response.data["items"]
              if item["source_type"] == "stream" and item["stream_category"] == "workout"
              and item["url"].startswith("https://") and not item["is_mine"]]
    assert not {"Электроника · Livestream", "Электроника · Housebomb Fn"}.intersection(titles)
    for title in ("DJ-сеты · Tomorrowland One World Radio", "DJ-сеты · AH.FM",
                  "Hardstyle · Q-dance Radio", "Festival EDM · Tomorrowland Anthems",
                  "Nu Metal · Limp Bizkit Radio", "Nu Metal · Korn Radio",
                  "Хип-хоп · Hiphop Forever", "Хип-хоп · Oldschool HipHop",
                  "Хип-хоп · Eminem Radio", "Хип-хоп · Baby Keem Radio"):
        assert titles.count(title) == 1
