from rest_framework.pagination import CursorPagination


class SocialCursorPagination(CursorPagination):
    page_size = 50
    page_size_query_param = "limit"
    max_page_size = 50
    ordering = "-id"


class FeedCursorPagination(SocialCursorPagination):
    ordering = ("-date", "-id")


class ChronologicalCursorPagination(SocialCursorPagination):
    ordering = ("created_at", "id")
