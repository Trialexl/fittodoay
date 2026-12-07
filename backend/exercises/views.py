from __future__ import annotations

from collections import defaultdict

from rest_framework import generics, serializers
from rest_framework.response import Response
from rest_framework.views import APIView

from workouts.models import Exercise_DB

from .models import CustomExercise
from .search import search_catalog, ranked_queryset
from .serializers import CustomExerciseSerializer, ExerciseSerializer


class ExerciseListView(generics.ListAPIView):
    serializer_class = ExerciseSerializer

    def get_queryset(self):
        class Window(serializers.Serializer):
            limit = serializers.IntegerField(required=False, min_value=1, max_value=100)
            offset = serializers.IntegerField(
                required=False, default=0, min_value=0, max_value=10000
            )

        window = Window(data=self.request.query_params)
        window.is_valid(raise_exception=True)
        result = search_catalog(
            query=self.request.query_params.get("q", ""),
            muscles=self.request.query_params.get("muscles", ""),
            equipment=self.request.query_params.get("equipment", ""),
            difficulty=self.request.query_params.get("difficulty", ""),
            category=self.request.query_params.get("category", ""),
            primary_only=self.request.query_params.get("primary_only") == "true",
            limit=window.validated_data.get("limit"),
            offset=window.validated_data["offset"],
        )
        queryset = ranked_queryset(result)
        ordering = self.request.query_params.get("ordering")
        if ordering:
            direction = "-" if ordering.startswith("-") else ""
            field = ordering.lstrip("-")
            ordering_map = {
                "name": "name_ru",
                "name_ru": "name_ru",
                "name_en": "name_en",
            }
            if field in ordering_map:
                queryset = queryset.order_by(f"{direction}{ordering_map[field]}")
        return queryset.distinct()


class ExerciseFacetsView(APIView):
    def get(self, request, *args, **kwargs):
        rows = list(Exercise_DB.objects.all().prefetch_related("muscles"))

        def facets(value_label_pairs):
            counts = defaultdict(set)
            labels = {}
            for exercise_id, value, label in value_label_pairs:
                if not value:
                    continue
                counts[value].add(exercise_id)
                labels[value] = label or value
            return [
                {"value": value, "label": labels[value], "count": len(ids)}
                for value, ids in sorted(
                    counts.items(), key=lambda item: labels[item[0]].lower()
                )
            ]

        return Response(
            {
                "total": len(rows),
                "equipment": facets(
                    (
                        item.pk,
                        item.equipment_en or item.equipment_ru,
                        item.equipment_ru or item.equipment_en,
                    )
                    for item in rows
                ),
                "difficulty": facets(
                    (
                        item.pk,
                        item.level_en or item.level_ru,
                        item.level_ru or item.level_en,
                    )
                    for item in rows
                ),
                "category": facets(
                    (
                        item.pk,
                        item.category_en or item.category_ru,
                        item.category_ru or item.category_en,
                    )
                    for item in rows
                ),
                "muscles": facets(
                    (
                        item.pk,
                        muscle.name_ru or muscle.name_en,
                        muscle.name_ru or muscle.name_en,
                    )
                    for item in rows
                    for muscle in item.muscles.all()
                ),
            }
        )


class ExerciseDetailView(generics.RetrieveAPIView):
    serializer_class = ExerciseSerializer
    queryset = Exercise_DB.objects.all().prefetch_related(
        "muscles", "instructions", "images"
    )


class CustomExerciseListCreateView(generics.ListCreateAPIView):
    serializer_class = CustomExerciseSerializer

    def get_queryset(self):
        return CustomExercise.objects.filter(user=self.request.user)


class CustomExerciseDetailView(generics.RetrieveUpdateDestroyAPIView):
    serializer_class = CustomExerciseSerializer

    def get_queryset(self):
        return CustomExercise.objects.filter(user=self.request.user)


# Create your views here.
