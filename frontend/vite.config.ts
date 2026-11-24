import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  const port = Number(env.VITE_PORT || env.PORT) || 5173;
  const backendUrl = env.VITE_BACKEND_URL || env.BACKEND_URL || 'http://localhost:8080';

  return {
    plugins: [react()],
    server: {
      port,
      strictPort: true,
      proxy: {
        '/api': {
          target: backendUrl,
          changeOrigin: true,
          configure: (proxy) => {
            proxy.on('error', (_err, _req, res) => {
              if (!res.headersSent) {
                res.writeHead(503, { 'Content-Type': 'application/json' });
                res.end(
                  JSON.stringify({
                    success: false,
                    message: `Backend server is unreachable at ${backendUrl}. Ensure PostgreSQL and the Spring Boot backend are running.`,
                  })
                );
              }
            });
          },
        },
      },
    },
  };
});
