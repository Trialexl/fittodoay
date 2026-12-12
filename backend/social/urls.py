from django.urls import path

from .views import (
    AvatarDetailView,
    AvatarView,
    CommentDeleteView,
    FeedView,
    FollowListView,
    FollowingListView,
    FollowRequestActionView,
    FollowRequestListView,
    FollowRequestRejectView,
    FollowView,
    NotificationListView,
    NotificationReadView,
    PrivacyView,
    ProfileDetailView,
    UserSearchView,
    WorkoutCommentListCreateView,
    WorkoutDetailView,
    WorkoutLikeView,
)

app_name = "social"

urlpatterns = [
    path("profile/<int:user_id>/", ProfileDetailView.as_view(), name="profile-detail"),
    path("users/", UserSearchView.as_view(), name="user-search"),
    path("users/<int:user_id>/follow/", FollowView.as_view(), name="follow"),
    path("followers/", FollowListView.as_view(), name="followers"),
    path("following/", FollowingListView.as_view(), name="following"),
    path("follow-requests/", FollowRequestListView.as_view(), name="follow-requests"),
    path(
        "follow-requests/<int:follow_id>/accept/",
        FollowRequestActionView.as_view(),
        name="follow-accept",
    ),
    path(
        "follow-requests/<int:follow_id>/reject/",
        FollowRequestRejectView.as_view(),
        name="follow-reject",
    ),
    path("feed/", FeedView.as_view(), name="feed"),
    path("workouts/<int:day_id>/", WorkoutDetailView.as_view(), name="workout-detail"),
    path("workouts/<int:day_id>/like/", WorkoutLikeView.as_view(), name="workout-like"),
    path(
        "workouts/<int:day_id>/comments/",
        WorkoutCommentListCreateView.as_view(),
        name="workout-comments",
    ),
    path(
        "comments/<int:comment_id>/", CommentDeleteView.as_view(), name="comment-delete"
    ),
    path("notifications/", NotificationListView.as_view(), name="notifications"),
    path(
        "notifications/read/", NotificationReadView.as_view(), name="notifications-read"
    ),
    path("avatar/", AvatarView.as_view(), name="avatar"),
    path("avatar/<int:user_id>/", AvatarDetailView.as_view(), name="avatar-detail"),
    path("privacy/", PrivacyView.as_view(), name="privacy"),
]
