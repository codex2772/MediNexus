/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_DEV_TENANT_SLUG?: string;
  readonly VITE_API_PROXY_TARGET?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
