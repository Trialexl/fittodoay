from django.contrib import admin

from .models import DayTemplate, ProgramFolder, ProgramPreset, TemplateExercise


class TemplateExerciseInline(admin.TabularInline):
    model = TemplateExercise
    extra = 0


@admin.register(ProgramFolder)
class ProgramFolderAdmin(admin.ModelAdmin):
    list_display = ("name", "user", "is_active", "sort_order")
    list_filter = ("is_active",)
    search_fields = ("name", "user__email")


@admin.register(DayTemplate)
class DayTemplateAdmin(admin.ModelAdmin):
    list_display = ("name", "folder", "schedule_type", "is_active", "sort_order")
    list_filter = ("schedule_type", "is_active")
    search_fields = ("name", "folder__name")
    inlines = [TemplateExerciseInline]


@admin.register(ProgramPreset)
class ProgramPresetAdmin(admin.ModelAdmin):
    list_display = ("slug", "version", "published")
    list_filter = ("published",)

    def get_readonly_fields(self, request, obj=None):
        return ("slug", "version") if obj else ("version",)

    def has_delete_permission(self, request, obj=None):
        # Unpublish instead: deleting could let a slug restart at version 1.
        return False
