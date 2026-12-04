import { fileURLToPath, URL } from 'node:url';
import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';
import { VitePWA } from 'vite-plugin-pwa';

function basePath(value: string): string {
  if (!value.startsWith('/') || value.startsWith('//') || value.includes('..') || /[?#\\]/.test(value)) {
    throw new Error('VITE_BASE_PATH must be an absolute URL path, such as /Mewseum/ or /.');
  }
  return value.endsWith('/') ? value : `${value}/`;
}

export default defineConfig(({ command, mode }) => {
  const env = loadEnv(mode, process.cwd(), 'VITE_');
  const base = basePath(env.VITE_BASE_PATH || (command === 'serve' ? '/' : '/Mewseum/'));
  const escapedBase = base.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

  return {
    base,
    worker: { format: 'es' },
    resolve: { alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) } },
    plugins: [
      react(),
      tailwindcss(),
      VitePWA({
        registerType: 'prompt',
        injectRegister: false,
        scope: base,
        includeAssets: ['art/favicon.png', 'art/mimi-icon192.png', 'art/mimi-icon512.png'],
        manifest: {
          id: base,
          name: 'Mewseum — Your little cat archive',
          short_name: 'Mewseum',
          description: 'A beautifully kept home for every cat you love. Collect, organize, and revisit your cat pictures.',
          start_url: base,
          scope: base,
          display: 'standalone',
          orientation: 'any',
          background_color: '#FFFAF2',
          theme_color: '#FFFAF2',
          lang: 'en',
          categories: ['photo', 'lifestyle'],
          icons: [
            { src: `${base}art/mimi-icon192.png`, sizes: '192x192', type: 'image/png', purpose: 'any' },
            { src: `${base}art/mimi-icon512.png`, sizes: '512x512', type: 'image/png', purpose: 'any' },
            { src: `${base}art/mimi-icon512.png`, sizes: '512x512', type: 'image/png', purpose: 'maskable' },
          ],
        },
        workbox: {
          cacheId: 'mewseum-shell',
          globPatterns: ['**/*.{js,css,html,ico,png,svg,webp,gif,woff2,json,webmanifest}'],
          globIgnores: ['**/*.map'],
          maximumFileSizeToCacheInBytes: 3 * 1024 * 1024,
          cleanupOutdatedCaches: true,
          clientsClaim: true,
          skipWaiting: false,
          navigateFallback: `${base}index.html`,
          navigateFallbackAllowlist: [new RegExp(`^${escapedBase}`)],
          navigateFallbackDenylist: [/\/api(?:\/|$)/, /\.[^/]+$/],
          // Precache only build files. Never persist private API responses in Cache Storage.
          runtimeCaching: [],
        },
        devOptions: { enabled: false },
      }),
    ],
    build: { target: 'es2022' },
  };
});
