import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, '.', 'VITE_');
  return {
    base: '/staff/',
    plugins: [react()],
    build: {
      target: 'es2022',
      sourcemap: false,
      cssMinify: true
    },
    server: {
      proxy: {
        '/api': {
          target: env.VITE_API_ORIGIN ?? 'https://localhost:8443',
          changeOrigin: true,
          secure: false
        }
      }
    }
  };
});
