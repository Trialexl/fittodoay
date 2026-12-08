import pytest
from django.contrib.auth import get_user_model
from rest_framework.test import APIClient
from workouts.models import Exercise_DB, ExerciseMuscle
from exercises.search import search_catalog
from agents.tools import ProgramReadTools

pytestmark = pytest.mark.django_db


def exercise(pk, name, *, muscle="Широчайшие", equipment="dumbbell", secondary=False):
    item = Exercise_DB.objects.create(
        id=pk, name_ru=name, name_en=pk.replace("_", " "), equipment_en=equipment
    )
    ExerciseMuscle.objects.create(
        exercise=item, name_ru=muscle, name_en="", is_primary=not secondary
    )
    return item


@pytest.fixture
def catalog():
    correct = exercise("One_Arm_Dumbbell_Row", "Тяга гантели в наклоне одной рукой")
    exercise(
        "Wrong_Equipment", "Тяга штанги в наклоне одной рукой", equipment="barbell"
    )
    exercise("Wrong_Muscle", "Тяга гантели одной рукой к подбородку", muscle="Плечи")
    exercise("Secondary", "Тяга гантелей", secondary=True)
    return correct


def test_keywords_muscles_equipment_are_joint_constraints(catalog):
    rows = search_catalog(
        query="тяга гантели",
        muscles="широчайшие",
        equipment="гантели",
        primary_only=True,
    )
    assert [item.pk for item in rows.exercises] == [catalog.pk]
    assert rows.total == 1
    assert (
        search_catalog(
            query="тяга", muscles="широчайшие", equipment="гантели", primary_only=False
        ).total
        == 2
    )
    assert (
        search_catalog(
            query="тяга", muscles="широчайшие", exclude_equipment=["dumbbell"]
        ).total
        == 1
    )


def test_query_order_aliases_and_yo(catalog):
    assert (
        catalog in search_catalog(query="тяга гантели одной рукой в наклоне").exercises
    )
    assert (
        catalog in search_catalog(query="dumbbell row", muscles="широчайшие").exercises
    )
    press = exercise("Press", "Жим гантелей лёжа", muscle="Грудь")
    assert search_catalog(query="жим гантелей лежа").exercises == [press]


def test_no_alphabet_fallback_and_empty_filter_results(catalog):
    assert search_catalog(query="несуществующее движение").total == 0
    assert search_catalog(muscles="пресс", equipment="гантели").total == 0


def test_ui_mcp_and_internal_tools_share_search(catalog):
    user = get_user_model().objects.create_user(
        email="search@example.test", password="test"
    )
    client = APIClient()
    client.force_authenticate(user=user)
    params = {
        "q": "тяга гантели",
        "muscles": "широчайшие",
        "equipment": "гантели",
        "primary_only": "true",
    }
    response = client.get("/api/exercises/", params)
    assert response.status_code == 200
    assert [item["id"] for item in response.data] == [catalog.pk]
    tools = ProgramReadTools(user)
    result = tools.execute(
        "search_exercises",
        {
            "query": params["q"],
            "muscles": params["muscles"],
            "equipment": params["equipment"],
            "primary_only": True,
        },
    )
    assert [item["id"] for item in result["results"]] == [catalog.pk]
    assert "primary_muscles" in result["results"][0]
    assert result["results"][0]["equipment"] == "dumbbell"


def test_catalog_facets_and_card_metadata_support_guide_filters():
    user = get_user_model().objects.create_user(email="guide@example.test")
    dumbbell = exercise("Guide_Dumbbell", "Жим гантелей", muscle="Грудь", equipment="dumbbell")
    dumbbell.equipment_ru = "гантели"
    dumbbell.level_en = "beginner"
    dumbbell.level_ru = "начальный"
    dumbbell.category_en = "strength"
    dumbbell.category_ru = "силовые"
    dumbbell.save()
    cable = exercise("Guide_Cable", "Сведение рук", muscle="Грудь", equipment="cable")
    cable.equipment_ru = "блок"
    cable.level_en = "intermediate"
    cable.level_ru = "средний"
    cable.category_en = "strength"
    cable.category_ru = "силовые"
    cable.save()
    client = APIClient()
    client.force_authenticate(user=user)

    facets = client.get("/api/exercises/facets/")
    assert facets.status_code == 200
    assert facets.data["total"] == 2
    assert {item["value"] for item in facets.data["equipment"]} == {"dumbbell", "cable"}
    assert {item["label"] for item in facets.data["difficulty"]} == {"начальный", "средний"}
    assert facets.data["muscles"] == [{"value": "Грудь", "label": "Грудь", "count": 2}]

    response = client.get("/api/exercises/", {"difficulty": "beginner", "category": "strength"})
    assert response.status_code == 200
    assert [item["id"] for item in response.data] == [dumbbell.pk]
    assert response.data[0]["equipment"] == "гантели"
    assert response.data[0]["category"] == "силовые"
    assert response.data[0]["primary_muscles"] == ["Грудь"]


def test_catalog_filters_use_or_within_a_facet_and_and_between_facets():
    user = get_user_model().objects.create_user(email="multi-filter@example.test")
    chest_dumbbell = exercise(
        "Chest_Dumbbell", "Жим гантелей", muscle="Грудь", equipment="dumbbell"
    )
    chest_dumbbell.level_en = "beginner"
    chest_dumbbell.category_en = "strength"
    chest_dumbbell.save()
    triceps_cable = exercise(
        "Triceps_Cable", "Разгибание рук", muscle="Трицепс", equipment="cable"
    )
    triceps_cable.level_en = "intermediate"
    triceps_cable.category_en = "strength"
    triceps_cable.save()
    exercise("Legs_Barbell", "Приседания", muscle="Квадрицепсы", equipment="barbell")

    client = APIClient()
    client.force_authenticate(user=user)
    response = client.get(
        "/api/exercises/?muscles=Грудь&muscles=Трицепс&equipment=dumbbell&equipment=cable&category=strength"
    )

    assert response.status_code == 200
    assert {item["id"] for item in response.data} == {
        chest_dumbbell.pk,
        triceps_cable.pk,
    }


def test_paging_preserves_total_and_validates_window(catalog):
    user = get_user_model().objects.create_user(email="window@example.test")
    tools = ProgramReadTools(user)
    first = tools.execute("search_exercises", {"limit": 1})
    second = tools.execute("search_exercises", {"limit": 1, "offset": 1})
    assert first["total"] == second["total"] == 4
    assert first["results"][0]["id"] != second["results"][0]["id"]
    assert (
        tools.execute("search_exercises", {"limit": 1000})["error"]
        == "invalid_arguments"
    )
    assert (
        tools.execute("search_exercises", {"user_id": 1})["error"]
        == "invalid_arguments"
    )


def test_secondary_muscle_participates_by_default_in_api_and_assistant():
    row = exercise(
        "One-Arm_Dumbbell_Row",
        "Тяга гантели в наклоне одной рукой",
        muscle="Средняя спина",
    )
    ExerciseMuscle.objects.create(
        exercise=row, name_ru="Широчайшие", name_en="lats", is_primary=False
    )
    user = get_user_model().objects.create_user(email="secondary-search@example.test")
    params = {
        "query": "тяга гантели одной рукой",
        "muscles": "широчайшие",
        "equipment": "гантели",
    }
    tool = ProgramReadTools(user)
    result = tool.execute("search_exercises", params)
    assert [item["id"] for item in result["results"]] == [row.pk]
    assert result["filters"]["primary_only"] is False
    assert result["results"][0]["primary_muscles"] == ["Средняя спина"]
    assert result["results"][0]["secondary_muscles"] == ["Широчайшие"]
    assert (
        tool.execute("search_exercises", {**params, "primary_only": True})["total"] == 0
    )
    client = APIClient()
    client.force_authenticate(user=user)
    response = client.get(
        "/api/exercises/",
        {
            "q": params["query"],
            "muscles": params["muscles"],
            "equipment": params["equipment"],
        },
    )
    assert response.status_code == 200
    assert [item["id"] for item in response.data] == [row.pk]


def test_primary_match_ranks_higher_but_exact_secondary_name_is_preserved():
    primary = exercise("primary", "Тяга гантели широким хватом")
    secondary = exercise("secondary", "Тяга гантели узким хватом", secondary=True)
    result = search_catalog(
        query="тяга гантели", muscles="широчайшие", equipment="гантели"
    )
    assert [item.pk for item in result.exercises] == [primary.pk, secondary.pk]
    assert (
        search_catalog(query=secondary.name_ru, muscles="широчайшие").exercises[0].pk
        == secondary.pk
    )


def test_shoulder_fly_query_includes_lateral_raises_without_dropping_constraints():
    lateral = exercise("Dumbbell_Raise", "Подъемы гантелей в стороны", muscle="Плечи")
    seated = exercise(
        "Seated_Side_Lateral_Raise", "Разведения гантелей сидя", muscle="Плечи"
    )
    chest = exercise("Chest_Fly", "Разведения гантелей лежа", muscle="Грудь")
    ExerciseMuscle.objects.create(
        exercise=chest, name_ru="Плечи", name_en="shoulders", is_primary=False
    )
    exercise("Front_Raise", "Подъемы гантелей перед собой", muscle="Плечи")
    exercise("Shoulder_Press", "Жим гантелей сидя", muscle="Плечи")
    exercise("Dumbbell_Side_Curl", "Боковой подъем гантели на бицепс", muscle="Плечи")
    exercise(
        "Cable_Lateral_Raise",
        "Подъемы рук в стороны",
        muscle="Плечи",
        equipment="cable",
    )
    exercise("Calf_Raise", "Подъемы на носки в стороны", muscle="Икроножные")
    user = get_user_model().objects.create_user(email="shoulder-fly@example.test")
    result = ProgramReadTools(user).execute(
        "search_exercises",
        {"query": "разведения", "muscles": "плечи", "equipment": "гантели"},
    )
    ids = [item["id"] for item in result["results"]]
    assert set(ids) == {lateral.pk, seated.pk, chest.pk}
    assert ids.index(lateral.pk) < ids.index(chest.pk)
    assert ids.index(seated.pk) < ids.index(chest.pk)
    assert [
        item.pk
        for item in search_catalog(query=chest.name_ru, muscles="плечи").exercises
    ] == [chest.pk]
    assert [
        item.pk
        for item in search_catalog(
            query="разведения сидя", muscles="плечи", equipment="гантели"
        ).exercises
    ] == [seated.pk]
