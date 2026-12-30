// Règles communes à la page et à la petite fenêtre : dates, texte, adresses bloquées.
// Avant le 1er janvier 2027 : blocage au choix. Ensuite : verrouillé jusqu'au 1er juin 2027.
'use strict';

const BFV_DEBUT = Date.parse('2027-01-01T00:00:00+01:00'); // minuit, heure de Paris
const BFV_FIN = Date.parse('2027-06-01T00:00:00+02:00'); // minuit, heure de Paris
const BFV_MESSAGE = ['À quoi tu joues ?!?', "Tu n'as rien à chercher ici !"];

function bfvSite(hote) {
  const m = /(?:^|\.)(youtube|youtube-nocookie|instagram|facebook|tiktok|snapchat)\.com\.?$/.exec(hote);
  return m ? m[1].replace('-nocookie', '') : null;
}

// Vrai si toute la page doit être couverte par l'écran noir.
function bfvAdresseBloquee(adresse) {
  let url;
  try { url = new URL(adresse); } catch { return false; }
  const site = bfvSite(url.hostname);
  if (!site) return false;
  if (site === 'tiktok') return true;
  // Sous-domaines d'aide ou d'entreprise (help.instagram.com…) : jamais couverts.
  if (/^(help|about|business|developers|creators|newsroom|transparency)\./.test(url.hostname)) return false;
  let chemin = url.pathname;
  try { chemin = decodeURIComponent(chemin); } catch { /* adresse mal encodée : gardée telle quelle */ }
  chemin = chemin.replace(/\/{2,}/g, '/').toLowerCase();
  switch (site) {
    case 'youtube':
      // /shorts/…, et l'onglet Shorts d'une chaîne (toutes ses formes d'adresse), d'un son ou d'un hashtag
      return /^\/shorts(\/|$)|^\/(@[^/]+|(channel|c|user|hashtag|source|feed)\/[^/]+|(?!(c|user|channel|hashtag|source|feed|creators|howyoutubeworks|trends)\/)[^/@]+)\/shorts\/?$/.test(chemin);
    case 'instagram':
      // /reels/, /reel/…, ou les mêmes sous un nom de compte
      return /^\/([^/]+\/)?reels?(\/|$)/.test(chemin);
    case 'facebook':
      if (chemin.startsWith('/plugins/')) return bfvAdresseBloquee(url.searchParams.get('href'));
      // Reels et liens de partage, puis l'onglet Reels d'une page, d'un profil ou d'un groupe
      return /^\/(watch\/)?reels?(\/|$)|^\/share\/r\//.test(chemin) ||
        /^\/((groups|people\/[^/]+)\/[^/]+|(?!(help|business|creators|groups|hashtag)\/)[^/]+)\/reels?(_tab)?(\/\d+)?\/?$/.test(chemin) ||
        url.searchParams.get('sk') === 'reels_tab';
    case 'snapchat':
      // Spotlight, seul ou sous un profil, et l'onglet Spotlight d'un profil (#spotlight)
      return /^\/([a-z]{2}(-[a-z]{2})?\/)?((@[^/]+|add\/[^/]+)\/)?spotlight(\/|$)/.test(chemin) ||
        /^spotlight$/i.test(url.searchParams.get('tab') || '') || /^#spotlight/i.test(url.hash);
  }
  return false;
}

// Heure du serveur d'un des sites, NaN si impossible. Aucune donnée n'est envoyée.
async function bfvHeureServeur(origine, signal) {
  try {
    const adresse = new URL(`/robots.txt?bfv=${Date.now()}`, origine);
    const reponse = await fetch(adresse, { method: 'HEAD', cache: 'no-store', credentials: 'omit', signal });
    return Date.parse(reponse.headers.get('date')) + 1000 * (Number(reponse.headers.get('age')) || 0);
  } catch {
    return NaN;
  }
}

// Jour de calendrier à Paris, « AAAA-MM-JJ ».
function bfvJour(instant) {
  return new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Europe/Paris', year: 'numeric', month: '2-digit', day: '2-digit'
  }).format(instant);
}

// Jours de calendrier avant le 1er juin 2027.
function bfvJoursRestants(maintenant = Date.now()) {
  return Math.max(0, Math.round((Date.parse(bfvJour(BFV_FIN)) - Date.parse(bfvJour(maintenant))) / 86400000));
}
