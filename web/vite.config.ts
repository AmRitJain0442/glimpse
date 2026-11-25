import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vite';
import { glimpse } from './build/plugin.ts';
import { ICONS } from './src/icons.ts';

export default defineConfig({
  // Relative base so the same build works at a GitHub Pages project path
  // (/<repo>/), a custom domain root, or opened from disk.
  base: './',
  plugins: [glimpse({ brandDir: fileURLToPath(new URL('../brand', import.meta.url)), icons: ICONS })],
  build: {
    outDir: 'dist',
    emptyOutDir: true,
    target: 'es2022',
    cssMinify: true,
    assetsInlineLimit: 0,
  },
});
