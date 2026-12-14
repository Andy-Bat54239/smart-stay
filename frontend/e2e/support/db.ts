import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import pg from 'pg';

/** The e2e database (recreated by e2e/start-api.sh for each run). */
const pool = new pg.Pool({ host: 'localhost', port: 5442, user: 'smartstay', password: 'smartstay', database: 'smartstay_e2e', max: 2 });

export async function query<T = Record<string, unknown>>(sql: string, params: unknown[] = []): Promise<T[]> {
  const r = await pool.query(sql, params);
  return r.rows as T[];
}

export async function one<T = Record<string, unknown>>(sql: string, params: unknown[] = []): Promise<T> {
  const rows = await query<T>(sql, params);
  if (!rows.length) throw new Error(`No row for: ${sql}`);
  return rows[0];
}

/**
 * The 6-digit code in the newest message sent to this person (by account email, or a phone/email recipient) after
 * `since`. The dev senders store message bodies in outbound_message. Waits up to 10 s for it to arrive.
 */
export async function codeFor(who: string, since: Date): Promise<string> {
  for (let i = 0; i < 40; i++) {
    const rows = await query<{ body: string }>(
      `SELECT m.body FROM outbound_message m
         LEFT JOIN app_user u ON u.email = $1
        WHERE (m.recipient = $1 OR m.recipient = u.phone OR m.recipient = u.email) AND m.at > $2 AND m.body ~ '\\d{6}'
        ORDER BY m.at DESC LIMIT 1`,
      [who, since],
    );
    const m = rows[0]?.body.match(/\b(\d{6})\b/);
    if (m) return m[1];
    await new Promise((r) => setTimeout(r, 250));
  }
  throw new Error(`No code sent to ${who} since ${since.toISOString()}`);
}

/** The demo accounts' password, read from the dev profile (not copied into the tests). */
export const DEV_PASSWORD = (() => {
  const yml = readFileSync(fileURLToPath(new URL('../../../backend/src/main/resources/application-dev.yml', import.meta.url)), 'utf8');
  const m = yml.match(/^\s+password:\s*(\S+)/m);
  if (!m) throw new Error('smartstay.dev.password not found in application-dev.yml');
  return m[1];
})();

export async function closeDb() {
  await pool.end();
}
