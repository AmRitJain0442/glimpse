// Entry point. Each feature lives in its own module and is wired up here.
import './styles/fonts.css';
import './styles/base.css';
import './styles/dots.css';
import './styles/layout.css';
import { initNav } from './nav.ts';
import { initDotReveal } from './reveal.ts';
import { initTheme } from './theme.ts';

initTheme();
initNav();
initDotReveal();
