import { cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { SocialAvatar } from './SocialAvatar';

afterEach(() => {
  cleanup();
  localStorage.clear();
  vi.unstubAllGlobals();
});

describe('SocialAvatar', () => {
  it('shows the profile photo with an accessible name', () => {
    render(<SocialAvatar displayName="Анна" avatarUrl="/api/social/avatar/7/" />);

    const image = screen.getByRole('img', { name: 'Анна' });
    expect(image.getAttribute('src')).toBe('/api/social/avatar/7/');
  });

  it('falls back to the first display-name letter', () => {
    render(<SocialAvatar displayName="Борис" />);

    expect(screen.getByLabelText('Борис').textContent).toBe('Б');
  });
});
it('loads protected avatar bytes only through the configured API', async () => {
  localStorage.setItem('token', 'fixture');
  const request = vi.fn(async () => new Response(new Blob(['image'])));
  vi.stubGlobal('fetch', request);
  vi.stubGlobal(
    'URL',
    class extends URL {
      static createObjectURL = vi.fn(() => 'blob:avatar');
      static revokeObjectURL = vi.fn();
    },
  );
  const { unmount } = render(
    <SocialAvatar
      displayName="Анна"
      avatarUrl="https://untrusted.invalid/api/social/avatar/2/"
    />,
  );
  await waitFor(() =>
    expect(screen.getByRole('img').getAttribute('src')).toBe('blob:avatar'),
  );
  expect(request).toHaveBeenCalledWith(
    expect.stringMatching(/^(?:https?:\/\/localhost:8000)?\/api\/social\/avatar\/2\/$/),
    expect.objectContaining({ headers: { Authorization: 'Token fixture' } }),
  );
  unmount();
  expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:avatar');
});
