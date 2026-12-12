from __future__ import annotations

from collections import defaultdict
from mimetypes import guess_type

from django.http import FileResponse
from django.shortcuts import get_object_or_404
from rest_framework import generics, serializers, status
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
            muscles=self.request.query_params.getlist("muscles"),
            equipment=self.request.query_params.getlist("equipment"),
            difficulty=self.request.query_params.getlist("difficulty"),
            category=self.request.query_params.getlist("category"),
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

    def destroy(self, request, *args, **kwargs):
        from programs.models import TemplateExercise

        exercise = self.get_object()
        usages = list(
            TemplateExercise.objects.filter(custom_exercise=exercise)
            .select_related("template__folder")
            .order_by("id")
        )
        if usages:
            return Response(
                {
                    "detail": "Упражнение используется в тренировочной программе.",
                    "usage_count": len(usages),
                    "usages": [
                        {
                            "template_exercise_id": usage.pk,
                            "program_id": usage.template.folder_id,
                            "program_name": usage.template.folder.name,
                            "day_id": usage.template_id,
                            "day_name": usage.template.name,
                        }
                        for usage in usages
                    ],
                },
                status=status.HTTP_409_CONFLICT,
            )
        return super().destroy(request, *args, **kwargs)


class CustomExercisePhotoView(APIView):
    def get(self, request, pk, *args, **kwargs):
        exercise = get_object_or_404(CustomExercise, pk=pk, user=request.user)
        if not exercise.photo:
            return Response(status=404)
        content_type = guess_type(exercise.photo.name)[0] or "application/octet-stream"
        return FileResponse(exercise.photo.open("rb"), content_type=content_type)


# Create your views here.
