from datetime import timedelta
from decimal import Decimal
import struct

import pytest
from django.contrib.auth import get_user_model
from rest_framework.test import APIClient

from workouts.models import WorkoutDay, WorkoutSetLog
from workouts.tests import TEST_DATE, _build_day_with_logs
from workouts.widget import build_workout_widget_data


User = get_user_model()


@pytest.mark.django_db
def test_completed_workout_widget_returns_private_png_with_comparison():
    user = User.objects.create_user(email="widget@example.com", password="pass")
    current, template_exercise = _build_day_with_logs(
        user,
        rep_override=10,
        weight_override=24,
        actual_reps=[10, 9, 8],
        actual_weights=[24, 24, 24],
    )
    current.status = WorkoutDay.Status.COMPLETED
    current.save(update_fields=["status"])

    previous = WorkoutDay.objects.create(
        user=user,
        date=TEST_DATE - timedelta(days=7),
        status=WorkoutDay.Status.COMPLETED,
        source_folder_ids=current.source_folder_ids,
        source_template_ids=current.source_template_ids,
        plan_snapshot=current.plan_snapshot,
    )
    for index, reps in enumerate([9, 8, 8], start=1):
        WorkoutSetLog.objects.create(
            workout_day=previous,
            template_exercise=template_exercise,
            set_index=index,
            actual_reps=reps,
            actual_weight=Decimal("24"),
        )

    anonymous = APIClient().get(f"/api/workouts/widget/?date={TEST_DATE.isoformat()}")
    assert anonymous.status_code in {401, 403}

    client = APIClient()
    client.force_authenticate(user=user)
    response = client.get(f"/api/workouts/widget/?date={TEST_DATE.isoformat()}")

    assert response.status_code == 200
    assert response["Content-Type"] == "image/png"
    body = response.content
    assert body.startswith(b"\x89PNG\r\n\x1a\n")
    width, height = struct.unpack(">II", body[16:24])
    assert width == 1080
    assert height >= 900
    assert response["Content-Disposition"].endswith(
        f'workout-{TEST_DATE.isoformat()}.png"'
    )


@pytest.mark.django_db
def test_widget_shows_orange_weight_down_badge_before_rep_comparison():
    user = User.objects.create_user(email="widget-down@example.com", password="***")
    current, template_exercise = _build_day_with_logs(
        user,
        rep_override=10,
        weight_override=24,
        actual_reps=[10, 9, 8],
        actual_weights=[24, 24, 24],
    )
    current.status = WorkoutDay.Status.COMPLETED
    current.save(update_fields=["status"])

    previous = WorkoutDay.objects.create(
        user=user,
        date=TEST_DATE - timedelta(days=7),
        status=WorkoutDay.Status.COMPLETED,
        source_folder_ids=current.source_folder_ids,
        source_template_ids=current.source_template_ids,
        plan_snapshot=current.plan_snapshot,
    )
    for index, (reps, weight) in enumerate([(9, 26), (8, 26), (8, 26)], start=1):
        WorkoutSetLog.objects.create(
            workout_day=previous,
            template_exercise=template_exercise,
            set_index=index,
            actual_reps=reps,
            actual_weight=Decimal(str(weight)),
        )

    rows = build_workout_widget_data(current)["rows"]
    assert rows[0]["badge"] == "вес ↓"
    assert rows[0]["tone"] == "orange"

