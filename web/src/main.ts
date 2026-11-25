// Entry point. Each feature lives in its own module and is wired up here.
import './styles/fonts.css';
import './styles/base.css';
import './styles/dots.css';
import './styles/layout.css';
import './styles/sections.css';
import { initNav } from './nav.ts';
import { initDotReveal } from './reveal.ts';
import { initTheme } from './theme.ts';
import { initMotion } from './motion.ts';

initTheme();
initNav();
initMotion();
initDotReveal();
