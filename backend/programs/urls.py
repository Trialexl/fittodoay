from django.urls import path
from rest_framework.routers import DefaultRouter

from .presets import CopyView, PresetList, PreviewView
from .views import DayTemplateViewSet, ProgramFolderViewSet, TemplateExerciseViewSet

router = DefaultRouter()
router.register(r"folders", ProgramFolderViewSet, basename="program-folder")
router.register(r"templates", DayTemplateViewSet, basename="day-template")
router.register(
    r"template-exercises", TemplateExerciseViewSet, basename="template-exercise"
)

urlpatterns = [
    path("presets/", PresetList.as_view()),
    path("presets/<slug:slug>/copy/", CopyView.as_view()),
    path("presets/<slug:slug>/preview/", PreviewView.as_view()),
    *router.urls,
]
