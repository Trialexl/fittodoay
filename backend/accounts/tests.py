from __future__ import annotations

import pytest
from django.contrib.auth import get_user_model
from rest_framework.test import APIClient

from accounts.models import UserProfile

User = get_user_model()


@pytest.mark.django_db
def test_android_placeholder_registration_only_blocked_in_production(settings):
    payload = {
        "email": "ANDROID-123@example.invalid",
        "password": "password123",
        "profile": {
            "goal": "strength",
            "gender": "other",
            "age": 30,
            "weight_kg": 75,
            "height_cm": 175,
            "level": "intermediate",
            "equipment": "gym",
        },
    }
    url = "/api/auth/register/"
    settings.DJANGO_ENVIRONMENT = "production"
    rejected = APIClient().post(url, payload, format="json")
    assert rejected.status_code == 400 and "email" in rejected.data
    assert not User.objects.filter(email__iexact=payload["email"]).exists()
    settings.DJANGO_ENVIRONMENT = "development"
    assert APIClient().post(url, payload, format="json").status_code == 201


@pytest.mark.django_db
def test_profile_reports_own_user_id_for_social_community():
    user = User.objects.create_user(email="athlete@test.example", password="password123")
    UserProfile.objects.create(
        user=user, goal="strength", gender="other", age=30, weight_kg=75,
        height_cm=175, level="intermediate", equipment="gym",
    )
    client = APIClient()
    client.force_authenticate(user)
    response = client.get("/api/profile/")
    assert response.status_code == 200
    assert response.data["user_id"] == user.id
    rejected = client.patch("/api/profile/", {"user_id": user.id + 1}, format="json")
    assert rejected.status_code == 200
    assert rejected.data["user_id"] == user.id


@pytest.mark.django_db
def test_login_ignores_existing_session_csrf_requirement():
    session_user = User.objects.create_user(
        email="session@example.com",
        password="session-password",
    )
    login_user = User.objects.create_user(
        email="login@example.com",
        password="login-password",
    )
    client = APIClient(enforce_csrf_checks=True)
    assert client.login(email=session_user.email, password="session-password")

    response = client.post(
        "/api/auth/login/",
        {"email": login_user.email, "password": "login-password"},
        format="json",
    )

    assert response.status_code == 200, response.content
    assert response.data["user"]["email"] == login_user.email
    assert response.data["token"]


@pytest.mark.django_db
def test_token_authenticated_preference_update_does_not_require_session_csrf():
    user = User.objects.create_user(
        email="preferences@example.com",
        password="preferences-password",
    )
    UserProfile.objects.create(
        user=user,
        goal=UserProfile.Goal.STRENGTH,
        gender=UserProfile.Gender.MALE,
        age=30,
        weight_kg=80,
        height_cm=180,
        level=UserProfile.Level.BEGINNER,
        equipment="dumbbells",
    )
    client = APIClient(enforce_csrf_checks=True)

    login_response = client.post(
        "/api/auth/login/",
        {"email": user.email, "password": "preferences-password"},
        format="json",
    )
    assert login_response.status_code == 200, login_response.content

    client.credentials(HTTP_AUTHORIZATION=f"Token {login_response.data['token']}")
    response = client.put(
        "/api/profile/preferences/",
        {"theme": "dark", "accent_color": "#a855f7"},
        format="json",
    )

    assert response.status_code == 200, response.content
    assert response.data["theme"] == "dark"
