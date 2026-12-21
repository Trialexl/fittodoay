'use client';

import { useState, useEffect } from 'react';
import { resolveApiUrl } from '@/lib/api';
import clsx from 'clsx';

export type SocialAvatarProps = {
  displayName: string;
  avatarUrl?: string | null;
  size?: 'sm' | 'md' | 'lg' | 'xl';
  className?: string;
};

const sizes = {
  sm: 'h-8 w-8 text-xs',
  md: 'h-10 w-10 text-sm',
  lg: 'h-14 w-14 text-lg',
  xl: 'h-24 w-24 text-2xl',
};

export function SocialAvatar({
  displayName,
  avatarUrl,
  size = 'md',
  className,
}: SocialAvatarProps) {
  const label = displayName.trim() || 'Пользователь';
  const initial = label.slice(0, 1).toUpperCase();
  const classes = clsx(
    'inline-flex shrink-0 items-center justify-center overflow-hidden rounded-full bg-primary/10 font-semibold text-primary ring-1 ring-slate-200 dark:ring-slate-700',
    sizes[size],
    className,
  );

  const [photo, setPhoto] = useState<{ url: string; source: string } | null>(null);
  const [failed, setFailed] = useState<string | null>(null);
  const path = avatarUrl?.match(
    /(?:^|https?:\/\/[^/]+)(\/api\/social\/avatar\/\d+\/(?:\?v=\d+)?)$/,
  )?.[1];
  const token =
    path && typeof window !== 'undefined' ? localStorage.getItem('token') : null;
  useEffect(() => {
    if (!path || !token || !avatarUrl) return;
    const controller = new AbortController();
    let objectUrl: string | undefined;
    async function load(source: string, route: string) {
      try {
        const response = await fetch(resolveApiUrl(route), {
          signal: controller.signal,
          headers: { Authorization: `Token ${token}` },
        });
        if (!response.ok) return;
        const blob = await response.blob();
        if (controller.signal.aborted) return;
        objectUrl = URL.createObjectURL(blob);
        setPhoto({ url: objectUrl, source });
      } catch {
        /* Keep the initial if the photo is unavailable. */
      }
    }
    void load(avatarUrl, path);
    return () => {
      controller.abort();
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [path, token, avatarUrl]);
  const src = token ? (photo?.source === avatarUrl ? photo?.url : null) : avatarUrl;
  if (src && src !== failed) {
    return (
      // Social avatar URLs may be authenticated API resources or object previews.
      // eslint-disable-next-line @next/next/no-img-element
      <img
        className={clsx(classes, 'object-cover')}
        src={src}
        onError={() => setFailed(src)}
        alt={label}
      />
    );
  }

  return (
    <span className={classes} role="img" aria-label={label}>
      {initial}
    </span>
  );
}
