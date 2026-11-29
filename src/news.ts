import wardrobe from './assets/news/wardrobe.jpg';
import brand from './assets/news/brand.png';
import accounts from './assets/news/accounts.jpg';
import modmenu from './assets/news/modmenu.jpg';

// Savira's news bundled with the launcher: shown when the live feed is not reachable. The in-game
// main menu's news card shows the same entries and pictures (client-mod textures/gui/news).
export type NewsItem = { kicker: string; date: string; title: string; body: string; image?: string };
export const news: NewsItem[] = [
  { kicker: 'Garderobe', date: '12. Okt', title: 'Skins und Capes im Launcher.', body: 'Skins verwalten, Vanilla-Capes wechseln und eigene Capes im Spiel tragen.', image: wardrobe },
  { kicker: 'Savira', date: '12. Okt', title: 'Neues Logo, neues Gesicht.', body: 'Im Launcher, im Spiel, auf dem Desktop und in Discord.', image: brand },
  { kicker: 'Launcher', date: '11. Okt', title: 'Mehrere Konten und Discord.', body: 'Konten per Klick wechseln, dazu Discord-Präsenz und eigener Eckenradius.', image: accounts },
  { kicker: 'Mod-Menü', date: '07. Okt', title: 'Jedes HUD-Element nach deinem Stil.', body: 'Hintergrund, Farben und Text für jede Anzeige direkt im Spiel einstellen.', image: modmenu }
];
