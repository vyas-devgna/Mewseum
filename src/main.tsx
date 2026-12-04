import React from 'react';
import ReactDOM from 'react-dom/client';
import '@fontsource-variable/dm-sans';
import '@fontsource-variable/nunito';
import '@fontsource-variable/caveat';
import '@/styles/globals.css';
import '@/index.css';
import { DirectionProvider } from '@/components/foundations/direction/direction';
import App from './App';

ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode><DirectionProvider locale="en-US"><App /></DirectionProvider></React.StrictMode>,
);
