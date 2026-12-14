/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** `api` to use the backend, anything else (or unset) for the built-in demo data. */
  readonly VITE_DATA_SOURCE?: 'api' | 'mock';
  /** Backend address for the dev proxy (default http://localhost:8088). */
  readonly VITE_API_TARGET?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
