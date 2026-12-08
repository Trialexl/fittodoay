from __future__ import annotations

from rest_framework import serializers

from workouts.models import Exercise_DB

from .models import CustomExercise


class ExerciseSerializer(serializers.ModelSerializer):
    name = serializers.SerializerMethodField()
    description = serializers.SerializerMethodField()
    target_muscles = serializers.SerializerMethodField()
    english_name = serializers.SerializerMethodField()
    difficulty = serializers.SerializerMethodField()
    common_errors = serializers.SerializerMethodField()
    images = serializers.SerializerMethodField()
    equipment = serializers.SerializerMethodField()
    category = serializers.SerializerMethodField()
    primary_muscles = serializers.SerializerMethodField()
    secondary_muscles = serializers.SerializerMethodField()

    class Meta:
        model = Exercise_DB
        fields = [
            "id",
            "name",
            "description",
            "target_muscles",
            "has_weight",
            "has_time",
            "default_weight",
            "default_time",
            "default_reps",
            "default_sets",
            "default_rest",
            "rating",
            "english_name",
            "difficulty",
            "common_errors",
            "images",
            "equipment",
            "category",
            "primary_muscles",
            "secondary_muscles",
        ]

    def get_name(self, obj):
        return obj.name

    def get_description(self, obj):
        return obj.description

    def get_target_muscles(self, obj):
        return obj.target_muscles

    def get_english_name(self, obj):
        return obj.english_name

    def get_difficulty(self, obj):
        return obj.difficulty

    def get_common_errors(self, obj):
        return obj.common_errors

    def get_images(self, obj):
        return [
            {"order": image.order, "path": image.path}
            for image in obj.images.order_by("order")
        ]

    def get_equipment(self, obj):
        return obj.equipment_ru or obj.equipment_en

    def get_category(self, obj):
        return obj.category_ru or obj.category_en

    def get_primary_muscles(self, obj):
        return [
            item.name_ru or item.name_en
            for item in obj.muscles.all()
            if item.is_primary
        ]

    def get_secondary_muscles(self, obj):
        return [
            item.name_ru or item.name_en
            for item in obj.muscles.all()
            if not item.is_primary
        ]


class CustomExerciseSerializer(serializers.ModelSerializer):
    source = serializers.CharField(read_only=True, default="custom")
    photo_url = serializers.SerializerMethodField()
    primary_muscles = serializers.ListField(
        child=serializers.CharField(), required=False, allow_empty=False
    )
    base_exercise = ExerciseSerializer(read_only=True)
    base_exercise_id = serializers.PrimaryKeyRelatedField(
        queryset=Exercise_DB.objects.all(),
        write_only=True,
        required=False,
        allow_null=True,
    )

    class Meta:
        model = CustomExercise
        fields = [
            "id",
            "name",
            "description",
            "target_muscles",
            "primary_muscles",
            "equipment",
            "difficulty",
            "category",
            "photo",
            "photo_url",
            "source",
            "has_weight",
            "has_time",
            "default_weight",
            "default_time",
            "default_reps",
            "default_sets",
            "default_rest",
            "base_exercise",
            "base_exercise_id",
        ]
        extra_kwargs = {
            "target_muscles": {"required": False},
            "equipment": {"required": False, "allow_blank": False},
            "difficulty": {"required": False, "allow_blank": False},
            "category": {"required": False, "allow_blank": False},
            "photo": {"write_only": True, "required": False},
        }

    def get_photo_url(self, obj):
        if not obj.photo:
            return None
        return f"/api/exercises/custom/{obj.pk}/photo/"

    def validate_primary_muscles(self, values):
        allowed = {
            muscle.name_ru or muscle.name_en
            for exercise in Exercise_DB.objects.all().prefetch_related("muscles")
            for muscle in exercise.muscles.all()
            if muscle.name_ru or muscle.name_en
        }
        if set(values) - allowed:
            raise serializers.ValidationError("Выберите мышцы из доступных вариантов.")
        return list(dict.fromkeys(values))

    def _validate_facet(self, value, fields, message):
        allowed = {
            getattr(item, field)
            for item in Exercise_DB.objects.all()
            for field in fields
            if getattr(item, field)
        }
        if value not in allowed:
            raise serializers.ValidationError(message)
        return value

    def validate_equipment(self, value):
        return self._validate_facet(
            value,
            ("equipment_en", "equipment_ru"),
            "Выберите оборудование из доступных вариантов.",
        )

    def validate_difficulty(self, value):
        return self._validate_facet(
            value,
            ("level_en", "level_ru"),
            "Выберите сложность из доступных вариантов.",
        )

    def validate_category(self, value):
        return self._validate_facet(
            value,
            ("category_en", "category_ru"),
            "Выберите тип из доступных вариантов.",
        )

    def validate_photo(self, value):
        if value.size > 8 * 1024 * 1024:
            raise serializers.ValidationError("Фотография должна быть не больше 8 МБ.")
        if getattr(value, "content_type", "") not in {
            "image/jpeg",
            "image/png",
            "image/webp",
        }:
            raise serializers.ValidationError("Поддерживаются JPG, PNG и WebP.")
        return value

    def validate(self, attrs):
        if "primary_muscles" not in attrs and attrs.get("target_muscles"):
            attrs["primary_muscles"] = [
                item.strip()
                for item in attrs["target_muscles"].replace("/", ",").split(",")
                if item.strip()
            ]
        existing_muscles = []
        if self.instance is not None:
            existing_muscles = self.instance.primary_muscles or [
                item.strip()
                for item in self.instance.target_muscles.replace("/", ",").split(",")
                if item.strip()
            ]
        if not attrs.get("primary_muscles") and not existing_muscles:
            raise serializers.ValidationError(
                {"primary_muscles": "Выберите хотя бы одну основную мышцу."}
            )
        return attrs

    def create(self, validated_data):
        base_exercise = validated_data.pop("base_exercise_id", None)
        user = self.context["request"].user
        primary_muscles = validated_data["primary_muscles"]
        return CustomExercise.objects.create(
            user=user,
            base_exercise=base_exercise,
            target_muscles=validated_data.pop(
                "target_muscles", ", ".join(primary_muscles)
            ),
            **validated_data,
        )

    def update(self, instance, validated_data):
        validated_data.pop("base_exercise_id", None)
        if "primary_muscles" in validated_data:
            validated_data["target_muscles"] = ", ".join(
                validated_data["primary_muscles"]
            )
        return super().update(instance, validated_data)
