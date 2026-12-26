export type SocialOwner = {
  id: number;
  nickname?: string | null;
  display_name: string;
  avatar_url?: string | null;
};

export type PersonalBest = { exercise_name: string; weight: number; reps: number | null };
export type SocialWidget = {
  planned_sets: number | null;
  completed_sets: number;
  total_reps: number;
  comparison: null | {
    previous_date: string;
    current_load: number;
    previous_load: number;
    delta_percent: number;
    partial: boolean;
  };
  rows: { name: string; current: string; previous: string | null; badge: string | null }[];
  recommendations: string[];
};
export type FeedItem = {
  widget?: SocialWidget | null;
  photo_url?: string | null;
  record?: PersonalBest | null;
  latest_comment?: SocialComment | null;
  fire_count?: number;
  fired_by_me?: boolean;
  id: number;
  owner: SocialOwner;
  date: string;
  program_name: string | null;
  day_name: string | null;
  exercise_count: number;
  completion_percent: number;
  set_count: number;
  tonnage: number | null;
  caption: string;
  show_weights: boolean;
  show_tonnage: boolean;
  audience: Privacy['workout_visibility'];
  published: boolean;
  duration_minutes: number | null;
  comments_enabled: boolean;
  muscles: string[];
  like_count: number;
  comment_count: number;
  liked_by_me: boolean;
};

export type WorkoutDetail = FeedItem & {
  sets: {
    id: number;
    exercise_name: string | null;
    actual_reps: number | null;
    actual_weight: number | null;
    actual_time: number | null;
    set_index: number;
  }[];
};
export type SocialComment = {
  id: number;
  user: SocialOwner;
  text: string;
  created_at: string;
  can_delete: boolean;
};
export type Status = 'accepted' | 'pending' | null;
export type Member = SocialOwner & {
  follow_status: Status;
  is_following: boolean;
  follows_me: boolean;
};
export type FollowRequest = { id: number; user: Member };
export type Profile = Member & {
  stats?: {
    activity?: { date: string; set_count: number }[];
    weekly_streak?: number;
    records?: (PersonalBest & { date: string })[];
    workouts_count: number;
    followers_count: number;
    following_count: number;
    likes_received: number;
  };
  workout_visibility: 'nobody' | 'friends' | 'followers';
};
export type Privacy = {
  auto_publish: boolean;
  show_weights: boolean;
  show_tonnage: boolean;
  notify_workouts: boolean;
  friends_count: number;
  followers_count: number;
  following_count: number;
  requests_count: number;
  display_name: string;
  nickname: string | null;
  workout_visibility: Profile['workout_visibility'];
  follow_policy: 'open' | 'approval';
};
export type Notice = {
  id: number;
  actor: Member | null;
  kind: string;
  count: number;
  message: string;
  created_at: string;
  workout_day_id: number | null;
  is_read: boolean;
};
