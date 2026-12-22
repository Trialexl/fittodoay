from django.db.models import Q

from accounts.models import User, UserProfile
from workouts.models import WorkoutDay
from .models import Follow, Publication, SocialNotification


def blocked_ids(user):
    return User.objects.filter(Q(blocks__target=user) | Q(blocked_by__owner=user)).values("pk")


def visible_days(viewer):
    outgoing = Follow.objects.filter(follower=viewer, status=Follow.Status.ACCEPTED)
    incoming = Follow.objects.filter(following=viewer, status=Follow.Status.ACCEPTED)
    shared = Q(user__is_active=True, user__profile__isnull=False,
               user_id__in=outgoing.values("following_id"), publication__published=True) & (
        Q(publication__audience="followers") |
        Q(publication__audience="friends", user_id__in=incoming.values("follower_id"))
    )
    shared &= ~Q(user_id__in=blocked_ids(viewer))
    shared &= Q(publication__legacy=False) | Q(user_id__in=outgoing.filter(legacy_access=True).values("following_id"))
    return WorkoutDay.objects.filter(Q(user=viewer) | shared, status__in=WorkoutDay.FINISHED_STATUSES).select_related("user__profile", "publication")


def friend_ids(user_id):
    links = Follow.objects.filter(status=Follow.Status.ACCEPTED)
    following = links.filter(follower_id=user_id).values("following_id")
    return links.filter(following_id=user_id, follower_id__in=following).values("follower_id")


def notify_publication(day):
    # Called under the day lock. Editing or republishing never duplicates an alert.
    existing = day.social_notifications.filter(kind="workout").values("recipient_id")
    friends = User.objects.filter(pk__in=friend_ids(day.user_id), is_active=True,
                                  profile__notify_workouts=True).exclude(pk__in=blocked_ids(day.user)).exclude(pk__in=existing)
    SocialNotification.objects.bulk_create([
        SocialNotification(actor_id=day.user_id, recipient_id=pk, kind=SocialNotification.Kind.WORKOUT, workout_day=day)
        for pk in friends.values_list("pk", flat=True)
    ])


def hide_on_resume(day):
    # A hidden row is also an opt-out marker for a subsequent completion.
    Publication.objects.update_or_create(workout_day=day, defaults={"published":False})


def publish_on_completion(day):
    prefs = UserProfile.objects.select_for_update().filter(user_id=day.user_id).first()
    if not prefs or not prefs.auto_publish or prefs.workout_visibility not in ("friends", "followers"):
        return
    _, created = Publication.objects.get_or_create(workout_day=day, defaults={
        "audience":prefs.workout_visibility, "published":True,
        "show_weights":prefs.show_weights, "show_tonnage":prefs.show_tonnage,
    })
    if created:
        notify_publication(day)
