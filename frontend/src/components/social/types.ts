export type SocialOwner = {
  id: number;
  display_name: string;
  avatar_url?: string | null;
};

export type FeedItem = {
  id: number;
  owner: SocialOwner;
  date: string;
  program_name: string;
  day_name: string;
  set_count: number;
  tonnage: number;
  muscles: string[];
  like_count: number;
  comment_count: number;
  liked_by_me: boolean;
};

export type WorkoutSet = {
  reps?: number | null;
  weight?: number | null;
  duration_seconds?: number | null;
  distance?: number | null;
};

export type WorkoutExercise = {
  id?: number | string;
  name: string;
  sets: WorkoutSet[];
};

export type WorkoutDetail = FeedItem & {
  can_view?: boolean;
  private?: boolean;
  exercises?: WorkoutExercise[];
  sets?: Array<WorkoutSet & { exercise_name?: string }>;
};

export type SocialComment = {
  id: number;
  author: SocialOwner;
  text?: string;
  body?: string;
  created_at: string;
  can_delete: boolean;
};

export type SocialProfile = SocialOwner & {
  email?: string;
  bio?: string;
  followers_count?: number;
  following_count?: number;
  workout_count?: number;
  is_private?: boolean;
  is_following?: boolean;
  follow_requested?: boolean;
  can_follow?: boolean;
};

export type FollowRequest = {
  id: number;
  user?: SocialOwner;
  from_user?: SocialOwner;
  requester?: SocialOwner;
};

export type SocialNotification = {
  id: number;
  text?: string;
  message?: string;
  created_at: string;
  is_read?: boolean;
  actor?: SocialOwner;
};

export function listFrom<T>(payload: T[] | { results?: T[] } | null | undefined): T[] {
  if (Array.isArray(payload)) return payload;
  return payload?.results ?? [];
}
