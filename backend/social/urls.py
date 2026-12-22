from django.urls import path

from . import motivation
from .views import (
    BlockView,
    BlockedView,
    PublicationsView,
    PublicationView,
    FriendsView,
    RemoveFollowerView,
    AvatarDetailView,
    AvatarView,
    CommentDeleteView,
    FeedView,
    WorkoutFireView,
    WorkoutPhotoView,
    ShareableView,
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
    path("motivation/challenges/", motivation.ChallengeView.as_view()),
    path("motivation/challenges/<int:pk>/respond/", motivation.RespondView.as_view()),
    path("motivation/", motivation.MotivationView.as_view()),
    path("motivation/ranking/", motivation.RankingView.as_view()),
    path("workouts/<int:day_id>/fire/", WorkoutFireView.as_view(), name="workout-fire"),
    path("workouts/<int:day_id>/photo/", WorkoutPhotoView.as_view(), name="workout-photo"),
    path("profile/<int:user_id>/workouts/", FeedView.as_view(), name="profile-workouts"),
    path("shareable/", ShareableView.as_view(), name="shareable"),
    path("users/<int:user_id>/block/", BlockView.as_view(), name="block"),
    path("blocked/", BlockedView.as_view(), name="blocked"),
    path("publications/", PublicationsView.as_view(), name="publications"),
    path("publications/<str:day_date>/", PublicationView.as_view(), name="publication"),
    path("friends/", FriendsView.as_view(), name="friends"),
    path("followers/<int:user_id>/", RemoveFollowerView.as_view(), name="remove-follower"),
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