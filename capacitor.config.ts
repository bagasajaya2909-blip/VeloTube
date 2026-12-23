import type { CapacitorConfig } from '@capacitor/cli';

const config: CapacitorConfig = {
  appId: 'app.velotube.player',
  appName: 'VeloTube',
  webDir: 'dist',
  server: {
    androidScheme: 'https',
  },
  android: {
    backgroundColor: '#09090B',
    allowMixedContent: false,
  },
};

export default config;
