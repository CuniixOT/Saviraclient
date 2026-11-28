import React from 'react';
import ReactDOM from 'react-dom/client';
import '@fontsource-variable/inter';
import '@fontsource-variable/jetbrains-mono';
import '@fontsource/silkscreen/400.css';
import '@fontsource/silkscreen/700.css';
import { App } from './App';
import { Setup } from './Setup';
import { LogWindow } from './LogWindow';
import './styles.css';
import './profile.css';
import './browse.css';
import './servers.css';
import './theme.css';
import './home.css';
import './season.css';
import './cases.css';
import './news.css';

// The same bundle serves the launcher and its installer; main.cjs picks the mode via the URL.
const mode = new URLSearchParams(location.search).get('mode');
ReactDOM.createRoot(document.getElementById('root')!).render(<React.StrictMode>{mode === 'setup' || mode === 'uninstall' ? <Setup mode={mode} /> : mode === 'logs' ? <LogWindow /> : <App />}</React.StrictMode>);
