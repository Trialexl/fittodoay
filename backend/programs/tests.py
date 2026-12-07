from __future__ import annotations


import pytest
from django.contrib.auth import get_user_model
from rest_framework.test import APIClient

from programs.models import DayTemplate, ProgramFolder, TemplateExercise
from workouts.models import Exercise_DB

User = get_user_model()


@pytest.mark.django_db
def test_template_creation_with_exercises():
    user = User.objects.create_user(email="prog@example.com", password="pass")
    client = APIClient()
    client.force_authenticate(user=user)
    folder = ProgramFolder.objects.get(user=user, name="Основные")
    exercise = Exercise_DB.objects.create(
        id="barbell_row",
        name_en="Barbell Row",
        name_ru="Тяга штанги",
        force_en="pull",
        force_ru="",
        level_en="intermediate",
        level_ru="средний",
        mechanic_en="compound",
        mechanic_ru="",
        equipment_en="barbell",
        equipment_ru="штанга",
        category_en="strength",
        category_ru="Силовая",
        default_sets=4,
        default_reps=8,
    )
    resp = client.post(
        "/api/programs/templates/",
        {
            "folder": folder.id,
            "name": "Спина",
            "comment": "",
            "schedule_type": DayTemplate.ScheduleType.WEEKLY,
            "schedule_config": {"days_of_week": [2]},
            "template_exercises": [
                {
                    "exercise_id": exercise.id,
                    "rep_override": 10,
                    "set_override": 3,
                }
            ],
        },
        format="json",
    )
    assert resp.status_code == 201, resp.content
    template = DayTemplate.objects.get(id=resp.data["id"])
    assert template.template_exercises.count() == 1
    te = template.template_exercises.first()
    assert te.rep_override == 10


@pytest.mark.django_db
def test_default_folder_created_on_user_signup():
    user = User.objects.create_user(email="auto@example.com", password="pass")
    folder_qs = ProgramFolder.objects.filter(user=user, name="Основные")
    assert folder_qs.exists()


@pytest.mark.django_db
def test_template_exercise_can_be_inserted_at_selected_position():
    user = User.objects.create_user(email="order@example.com", password="pass")
    client = APIClient()
    client.force_authenticate(user=user)
    folder = ProgramFolder.objects.get(user=user, name="Основные")
    template = DayTemplate.objects.create(folder=folder, name="День")

    exercises = []
    for index in range(3):
        exercises.append(
            Exercise_DB.objects.create(
                id=f"exercise_{index}",
                name_en=f"Exercise {index}",
                name_ru=f"Упражнение {index}",
                force_en="push",
                force_ru="",
                level_en="beginner",
                level_ru="начальный",
                mechanic_en="compound",
                mechanic_ru="",
                equipment_en="body only",
                equipment_ru="свой вес",
                category_en="strength",
                category_ru="Силовая",
            )
        )
    first = TemplateExercise.objects.create(
        template=template, exercise=exercises[0], sort_order=1
    )
    second = TemplateExercise.objects.create(
        template=template, exercise=exercises[1], sort_order=2
    )

    response = client.post(
        "/api/programs/template-exercises/",
        {"template": template.id, "exercise_id": exercises[2].id, "sort_order": 1},
        format="json",
    )

    assert response.status_code == 201, response.content
    first.refresh_from_db()
    second.refresh_from_db()
    created = TemplateExercise.objects.get(pk=response.data["id"])
    assert created.sort_order == 1
    assert first.sort_order == 2
    assert second.sort_order == 3
