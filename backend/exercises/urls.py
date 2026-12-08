from django.urls import path

from .views import (
    CustomExerciseDetailView,
    CustomExerciseListCreateView,
    CustomExercisePhotoView,
    ExerciseListView,
    ExerciseDetailView,
    ExerciseFacetsView,
)

app_name = "exercises"

urlpatterns = [
    path("exercises/", ExerciseListView.as_view(), name="exercise-list"),
    path("exercises/facets/", ExerciseFacetsView.as_view(), name="exercise-facets"),
    path(
        "exercises/custom/", CustomExerciseListCreateView.as_view(), name="custom-list"
    ),
    path(
        "exercises/custom/<int:pk>/",
        CustomExerciseDetailView.as_view(),
        name="custom-detail",
    ),
    path(
        "exercises/custom/<int:pk>/photo/",
        CustomExercisePhotoView.as_view(),
        name="custom-photo",
    ),
    # Keep literal routes before the catalog's string primary-key catch-all.
    path("exercises/<str:pk>/", ExerciseDetailView.as_view(), name="exercise-detail"),
]
