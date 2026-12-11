/**
 * Where the data comes from: `mock` (built-in demo data, the default and what Vercel serves) or `api`
 * (the Spring Boot backend, through the `/api` proxy in vite.config.ts). Set with VITE_DATA_SOURCE.
 */
export const DATA_SOURCE: 'api' | 'mock' = import.meta.env.VITE_DATA_SOURCE === 'api' ? 'api' : 'mock';
export const apiMode = DATA_SOURCE === 'api';
