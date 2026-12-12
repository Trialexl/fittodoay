import io

import pytest
from django.contrib.auth import get_user_model
from django.core.files.uploadedfile import SimpleUploadedFile
from PIL import Image
from rest_framework.test import APIClient

from exercises.models import CustomExercise
from programs.models import DayTemplate, ProgramFolder, TemplateExercise
from workouts.models import Exercise_DB, ExerciseMuscle

pytestmark = pytest.mark.django_db


def png_upload(name="exercise.png"):
    buffer = io.BytesIO()
    Image.new("RGB", (32, 32), "#2563eb").save(buffer, format="PNG")
    return SimpleUploadedFile(name, buffer.getvalue(), content_type="image/png")


def seed_facets():
    exercise = Exercise_DB.objects.create(
        id="Facet_Source",
        name_ru="Источник вариантов",
        equipment_en="dumbbell",
        equipment_ru="гантели",
        level_en="beginner",
        level_ru="начальный",
        category_en="strength",
        category_ru="силовые",
    )
    ExerciseMuscle.objects.create(
        exercise=exercise,
        name_ru="Грудь",
        name_en="chest",
        is_primary=True,
    )


def test_user_can_create_catalog_exercise_from_existing_facets_with_photo(
    tmp_path, settings
):
    settings.MEDIA_ROOT = tmp_path
    seed_facets()
    user = get_user_model().objects.create_user(email="custom-catalog@example.test")
    client = APIClient()
    client.force_authenticate(user=user)

    response = client.post(
        "/api/exercises/custom/",
        {
            "name": "Мой жим",
            "description": "Контролируемое движение.",
            "primary_muscles": ["Грудь"],
            "equipment": "dumbbell",
            "difficulty": "beginner",
            "category": "strength",
            "photo": png_upload(),
        },
        format="multipart",
    )

    assert response.status_code == 201, response.data
    assert response.data["source"] == "custom"
    assert response.data["primary_muscles"] == ["Грудь"]
    assert response.data["equipment"] == "dumbbell"
    assert response.data["difficulty"] == "beginner"
    assert response.data["category"] == "strength"
    assert response.data["photo_url"].endswith(
        f"/api/exercises/custom/{response.data['id']}/photo/"
    )
    custom = CustomExercise.objects.get(pk=response.data["id"])
    assert custom.target_muscles == "Грудь"
    assert custom.photo.name.startswith(f"custom_exercises/{user.pk}/")

    listing = client.get("/api/exercises/custom/")
    assert listing.status_code == 200
    assert [item["name"] for item in listing.data] == ["Мой жим"]

    photo = client.get(response.data["photo_url"])
    assert photo.status_code == 200
    assert photo["Content-Type"] == "image/png"


def test_custom_catalog_exercise_rejects_values_outside_facets():
    seed_facets()
    user = get_user_model().objects.create_user(email="invalid-custom@example.test")
    client = APIClient()
    client.force_authenticate(user=user)

    response = client.post(
        "/api/exercises/custom/",
        {
            "name": "Неверное упражнение",
            "primary_muscles": ["Неизвестная мышца"],
            "equipment": "spaceship",
            "difficulty": "impossible",
            "category": "magic",
        },
        format="json",
    )

    assert response.status_code == 400
    assert set(response.data) >= {
        "primary_muscles",
        "equipment",
        "difficulty",
        "category",
    }


def test_custom_photo_is_available_only_to_owner(tmp_path, settings):
    settings.MEDIA_ROOT = tmp_path
    seed_facets()
    owner = get_user_model().objects.create_user(email="photo-owner@example.test")
    stranger = get_user_model().objects.create_user(email="photo-stranger@example.test")
    client = APIClient()
    client.force_authenticate(user=owner)
    created = client.post(
        "/api/exercises/custom/",
        {
            "name": "Частное упражнение",
            "primary_muscles": ["Грудь"],
            "equipment": "dumbbell",
            "difficulty": "beginner",
            "category": "strength",
            "photo": png_upload("private.png"),
        },
        format="multipart",
    )
    assert created.status_code == 201

    client.force_authenticate(user=stranger)
    assert client.get(created.data["photo_url"]).status_code == 404


def test_referenced_custom_exercise_delete_returns_usage_conflict():
    user = get_user_model().objects.create_user(email="custom-used@example.test")
    custom = CustomExercise.objects.create(
        user=user,
        name="Тяга резинки",
        target_muscles="Спина",
        primary_muscles=["Спина"],
    )
    folder = ProgramFolder.objects.get(user=user, name="Основные")
    template = DayTemplate.objects.create(
        folder=folder,
        name="Спина",
        schedule_type=DayTemplate.ScheduleType.WEEKLY,
        schedule_config={"days_of_week": [0]},
    )
    TemplateExercise.objects.create(template=template, custom_exercise=custom)
    client = APIClient()
    client.force_authenticate(user=user)

    response = client.delete(f"/api/exercises/custom/{custom.pk}/")

    assert response.status_code == 409
    assert response.data == {
        "detail": "Упражнение используется в тренировочной программе.",
        "usage_count": 1,
        "usages": [
            {
                "template_exercise_id": TemplateExercise.objects.get(
                    custom_exercise=custom
                ).pk,
                "program_id": folder.pk,
                "program_name": "Основные",
                "day_id": template.pk,
                "day_name": "Спина",
            }
        ],
    }
    assert CustomExercise.objects.filter(pk=custom.pk).exists()
