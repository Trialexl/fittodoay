"use client";

import clsx from "clsx";

export type SocialAvatarProps = {
  displayName: string;
  avatarUrl?: string | null;
  size?: "sm" | "md" | "lg" | "xl";
  className?: string;
};

const sizes = {
  sm: "h-8 w-8 text-xs",
  md: "h-10 w-10 text-sm",
  lg: "h-14 w-14 text-lg",
  xl: "h-24 w-24 text-2xl",
};

export function SocialAvatar({
  displayName,
  avatarUrl,
  size = "md",
  className,
}: SocialAvatarProps) {
  const label = displayName.trim() || "Пользователь";
  const initial = label.slice(0, 1).toUpperCase();
  const classes = clsx(
    "inline-flex shrink-0 items-center justify-center overflow-hidden rounded-full bg-primary/10 font-semibold text-primary ring-1 ring-slate-200 dark:ring-slate-700",
    sizes[size],
    className,
  );

  if (avatarUrl) {
    return (
      // Social avatar URLs may be authenticated API resources or object previews.
      // eslint-disable-next-line @next/next/no-img-element
      <img className={clsx(classes, "object-cover")} src={avatarUrl} alt={label} />
    );
  }

  return (
    <span className={classes} role="img" aria-label={label}>
      {initial}
    </span>
  );
}
