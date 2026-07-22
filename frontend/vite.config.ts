import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';

// The SPA talks to the Spring edge through a dev proxy so the browser makes same-origin calls (no CORS)
// and the backend sees requests without a real <slug>.clinova.in host — which is exactly why local dev
// relies on the guarded X-Clinova-Dev-Tenant-Slug header the client attaches (ADR-0013 Step 7 / ADR-0027).
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  const target = env.VITE_API_PROXY_TARGET || 'http://localhost:8080';
  return {
    plugins: [react()],
    server: {
      port: 5173,
      proxy: {
        '/api': { target, changeOrigin: true },
        '/v3/api-docs': { target, changeOrigin: true },
      },
    },
  };
});
