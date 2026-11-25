import { defineConfig } from 'vite';

export default defineConfig({
  // Relative base so the same build works at a GitHub Pages project path
  // (/<repo>/), a custom domain root, or opened from disk.
  base: './',
  build: {
    outDir: 'dist',
    emptyOutDir: true,
    target: 'es2022',
    cssMinify: true,
    assetsInlineLimit: 0,
  },
});
