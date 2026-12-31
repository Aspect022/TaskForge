import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";

const gateway = process.env.GATEWAY_URL ?? "http://localhost:8080";

export default defineConfig({
  plugins: [react()],
  server: { port: 3000, proxy: { "/api": gateway, "/ws": { target: gateway, ws: true } } },
});
