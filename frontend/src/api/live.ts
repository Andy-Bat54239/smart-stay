// API mode: the server pushes what changed over Server-Sent Events (/api/events), so pages show
// other people's changes (a room marked clean, a payment received) without a manual reload.
import { useEffect, useRef } from 'react';
import { apiMode } from './mode';
import type { LiveNotice, LiveTopic } from './types';

/** Window event fired when the signed-in person's assistant conversation changed: `detail.conversationId`. */
export const CHAT_EVENT = 'smartstay:chat';
/** Window event with the topics that changed (`detail`), for pages that load their own data (the assistant inbox). */
export const CHANGE_EVENT = 'smartstay:change';
/** Window event fired when the signed-in person's access changed (a grant approved, revoked or ended). */
export const PERMISSIONS_EVENT = 'smartstay:permissions';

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
    source.addEventListener('change', (e) => {
      const topics: LiveTopic[] = JSON.parse((e as MessageEvent<string>).data).topics;
      handlers.current.onChange(topics);
      window.dispatchEvent(new CustomEvent(CHANGE_EVENT, { detail: topics }));
    });
    source.addEventListener('notice', (e) => handlers.current.onNotice(JSON.parse((e as MessageEvent<string>).data)));
    // the person's own assistant conversation changed (a receptionist replied or took it over)
    source.addEventListener('chat', (e) =>
      window.dispatchEvent(new CustomEvent(CHAT_EVENT, { detail: JSON.parse((e as MessageEvent<string>).data) })),
    );
    // our access changed: the session asks /auth/me again (menu and pages follow)
    source.addEventListener('permissions', () => window.dispatchEvent(new CustomEvent(PERMISSIONS_EVENT)));
    return () => source.close();
  }, [userId]);
}
