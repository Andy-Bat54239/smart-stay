// API mode: the server pushes what changed over Server-Sent Events (/api/events), so pages show
// other people's changes (a room marked clean, a payment received) without a manual reload.
import { useEffect, useRef } from 'react';
import { apiMode } from './mode';
import type { LiveNotice, LiveTopic } from './types';

/**
 * Follows /api/events while a user is signed in. `onChange` gets the topics that changed (empty after
 * a reconnect, when events may have been missed); `onNotice` gets new notices for this user.
 * The browser reconnects by itself after a network error; it stops after a 401 (signed out).
 */
export function useLiveEvents(userId: string | undefined, onChange: (topics: LiveTopic[]) => void, onNotice: (n: LiveNotice) => void) {
  const handlers = useRef({ onChange, onNotice });
  handlers.current = { onChange, onNotice };

  useEffect(() => {
    if (!apiMode || !userId || typeof EventSource === 'undefined') return;
    const source = new EventSource('/api/events');
    let connectedBefore = false;
    source.addEventListener('ready', () => {
      if (connectedBefore) handlers.current.onChange([]);
      connectedBefore = true;
    });
    source.addEventListener('change', (e) => handlers.current.onChange(JSON.parse((e as MessageEvent<string>).data).topics));
    source.addEventListener('notice', (e) => handlers.current.onNotice(JSON.parse((e as MessageEvent<string>).data)));
    return () => source.close();
  }, [userId]);
}
