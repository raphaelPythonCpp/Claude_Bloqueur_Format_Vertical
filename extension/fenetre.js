// Petite fenêtre : jours restants, progression, compteur et graphique des blocages, thème.
// Avant le 1er janvier seulement : bandeau avec le délai et le bouton Activer / Désactiver.
'use strict';

const $ = id => document.getElementById(id);
const JOUR = 86400000;
const pluriel = (n, mot) => `${n} ${mot}${n > 1 ? 's' : ''}`;

function choisir(theme) {
  document.documentElement.dataset.theme = theme;
  const bouton = document.querySelector(`input[value="${theme}"]`);
  if (bouton) bouton.checked = true;
}

// ---------- graphique F1 : total cumulé, comme la courbe de « Mon profil » (Digital Education) ----------

const SVG = 'http://www.w3.org/2000/svg';
const POINTS_VISIBLES = 31; // au-delà d'un mois, plus de points ronds

function trait(parent, balise, attributs, texte) {
  const e = document.createElementNS(SVG, balise);
  for (const [nom, valeur] of Object.entries(attributs)) e.setAttribute(nom, valeur);
  if (texte !== undefined) e.textContent = texte;
  parent.append(e);
  return e;
}

// Les jours sont comptés en UTC à partir de leur nom « AAAA-MM-JJ » : aucun piège d'heure d'été.
const court = t => new Date(t).toLocaleDateString('fr-FR', { day: '2-digit', month: '2-digit', timeZone: 'UTC' });
const long = t => new Date(t).toLocaleDateString('fr-FR', { day: 'numeric', month: 'long', timeZone: 'UTC' });

function dessiner(blocages, debut, H) {
  const W = 312, L = 34, R = 10, HAUT = 24, BAS = H - 28;
  const fin = Math.min(Date.parse(bfvJour(Date.now())), Date.parse(bfvJour(BFV_FIN)) - JOUR);
  const depart = Math.min(Date.parse(bfvJour(debut)), fin, ...Object.keys(blocages).map(j => Date.parse(j)));
  const points = [];
  let total = 0;
  for (let t = depart; t <= fin; t += JOUR) {
    total += blocages[new Date(t).toISOString().slice(0, 10)] || 0;
    points.push([t, total]);
  }
  const bout = Math.max(fin, depart + 3 * JOUR); // quatre dates différentes sous l'axe
  const sommet = Math.max(total, 4);
  const lignes = Math.min(5, Math.max(2, Math.floor((BAS - HAUT) / 18))); // moins si le graphique est resserré
  const pas = [1, 2, 5, 10, 20, 25, 50, 100, 200, 250, 500, 1000, 2000, 5000].find(p => sommet / p <= lignes) || 10000;
  const graduations = [];
  for (let v = 0; v < sommet; v += pas) if (v === 0 || sommet - v > pas * 0.35) graduations.push(v);
  graduations.push(sommet);
  const X = t => L + (t - depart) / (bout - depart) * (W - L - R);
  const Y = n => HAUT + (1 - n / sommet) * (BAS - HAUT);

  const svg = document.createElementNS(SVG, 'svg');
  svg.setAttribute('viewBox', `0 0 ${W} ${H}`);
  svg.setAttribute('role', 'img');
  svg.setAttribute('aria-label', `Blocages cumulés : ${pluriel(total, 'blocage')} depuis le ${long(depart)}`);
  trait(svg, 'text', { x: L, y: 12 }, `Blocages cumulés (total : ${total})`);
  for (const v of graduations) {
    trait(svg, 'line', { class: 'grille', x1: L, x2: W - R, y1: Y(v), y2: Y(v) });
    trait(svg, 'text', { x: L - 7, y: Y(v) + 4, 'text-anchor': 'end' }, v);
  }
  for (let k = 0; k <= 3; k++) {
    const t = depart + Math.round((bout - depart) / JOUR * k / 3) * JOUR;
    trait(svg, 'line', { class: 'grille verticale', x1: X(t), x2: X(t), y1: HAUT, y2: BAS });
    trait(svg, 'text', { x: X(t), y: BAS + 18, 'text-anchor': k === 0 ? 'start' : k === 3 ? 'end' : 'middle' }, court(t));
  }
  trait(svg, 'line', { class: 'axe', x1: L, x2: L, y1: HAUT, y2: BAS });
  trait(svg, 'line', { class: 'axe', x1: L, x2: W - R, y1: BAS, y2: BAS });
  trait(svg, 'polyline', { class: 'courbe', points: points.map(([t, n]) => `${X(t)},${Y(n)}`).join(' ') });
  if (points.length <= POINTS_VISIBLES) {
    for (const [t, n] of points) trait(svg, 'circle', { class: 'point', cx: X(t), cy: Y(n), r: 4 });
  }

  // Valeur d'un jour au survol, au clic ou aux flèches du clavier.
  const marque = trait(svg, 'circle', { class: 'marque', r: 7, visibility: 'hidden' });
  const zone = trait(svg, 'rect', { class: 'zone', x: L - 6, y: HAUT - 8, width: W - L - R + 12,
    height: BAS - HAUT + 16, tabindex: 0, 'aria-label': 'Valeur jour par jour : flèches gauche et droite' });
  const bulle = trait(svg, 'g', { class: 'bulle', visibility: 'hidden' });
  const fond = trait(bulle, 'rect', { height: 22, rx: 6 });
  const texte = trait(bulle, 'text', { 'text-anchor': 'middle' });
  let choisi = points.length - 1;

  function montrer(i) {
    choisi = Math.min(Math.max(i, 0), points.length - 1);
    const [t, n] = points[choisi];
    for (const e of [marque, bulle]) e.setAttribute('visibility', 'visible');
    marque.setAttribute('cx', X(t));
    marque.setAttribute('cy', Y(n));
    texte.textContent = `${long(t)} : ${pluriel(n, 'blocage')}`;
    const largeur = texte.getComputedTextLength() + 22;
    const x = Math.min(Math.max(X(t) + 12 - largeur, 2), W - largeur - 2);
    const y = Y(n) - 32 < 2 ? Y(n) + 11 : Y(n) - 32;
    for (const [nom, valeur] of Object.entries({ x, y, width: largeur })) fond.setAttribute(nom, valeur);
    texte.setAttribute('x', x + largeur / 2);
    texte.setAttribute('y', y + 15);
  }

  const cacher = () => { for (const e of [marque, bulle]) e.setAttribute('visibility', 'hidden'); };
  function viser(evenement) {
    const cadre = svg.getBoundingClientRect();
    const x = (evenement.clientX - cadre.left) / cadre.width * W;
    montrer(Math.round((x - X(depart)) / (X(depart + JOUR) - X(depart))));
  }

  for (const nom of ['mousemove', 'click']) zone.addEventListener(nom, viser);
  zone.addEventListener('mouseleave', cacher);
  zone.addEventListener('blur', cacher);
  zone.addEventListener('keydown', evenement => {
    const sens = { ArrowLeft: -1, ArrowRight: 1 }[evenement.key];
    if (sens) montrer(choisi + sens);
  });
  $('courbe').replaceChildren(svg);
  return total;
}

// ---------- date réelle avant le 1er janvier ----------

// Une horloge reculée ne rouvre pas la période libre : l'heure est demandée à l'un des sites
// (aucune donnée n'est envoyée). Sites injoignables : l'horloge du PC est crue.
let confirmation;
function confirmer() {
  confirmation ??= (async () => {
    const limite = AbortSignal.timeout(3000); // au-delà, Chrome oublierait le clic sur « Désinstaller »
    for (const origine of ['https://www.youtube.com', 'https://www.instagram.com', 'https://www.tiktok.com']) {
      const heure = await bfvHeureServeur(origine, limite);
      if (Number.isNaN(heure)) continue;
      if (heure >= BFV_DEBUT) await chrome.storage.local.set({ verrou: true });
      return;
    }
    confirmation = undefined; // aucun site joint : on redemandera au prochain clic
  })();
  return confirmation;
}

// Avant tout arrêt ou retrait : le verrou n'est-il pas déjà tombé ?
async function encoreLibre() {
  await confirmer();
  const { verrou } = await chrome.storage.local.get('verrou');
  return !verrou && Date.now() < BFV_DEBUT;
}

// ---------- contenu ----------

// « 2 j 1 h », « 5 h » ou « 12 min ».
function delai(millisecondes) {
  const heures = Math.floor(millisecondes / 3600000);
  if (heures >= 24) return `${Math.floor(heures / 24)} j ${heures % 24} h`;
  return heures ? `${heures} h` : `${Math.ceil(millisecondes / 60000)} min`;
}

async function afficher({ finVerifiee, verrou, actif, installe = Date.now(), blocages = {} }) {
  // « Alerte si mal activé » : accès aux sites et navigation privée.
  const sites = await chrome.permissions.contains({ origins: chrome.runtime.getManifest().host_permissions });
  const prive = await chrome.extension.isAllowedIncognitoAccess();
  const fini = typeof finVerifiee === 'number' && finVerifiee >= BFV_FIN && Date.now() >= BFV_FIN;
  const verrouille = !fini && (verrou === true || Date.now() >= BFV_DEBUT);
  if (verrouille && verrou !== true) chrome.storage.local.set({ verrou: true });
  const libre = !fini && !verrouille; // avant le 1er janvier
  const alerte = !fini && !(sites && prive);
  const jours = fini ? 0 : bfvJoursRestants();
  $('etat').textContent = fini ? 'Terminé' : libre && actif === false ? 'Désactivé' : alerte ? 'Incomplet' : 'Actif';
  $('jours').textContent = jours;
  $('unite').textContent = jours === 1 ? 'jour restant' : 'jours restants';
  // Horloge au-delà de la date mais fin pas encore vérifiée auprès d'un site.
  $('fin').textContent = fini ? 'terminé le 1er juin 2027'
    : Date.now() >= BFV_FIN ? 'ouvre un des sites pour confirmer la fin' : "jusqu'au 1er juin 2027";

  const part = fini ? 1 : Math.min(1, Math.max(0, (Date.now() - BFV_DEBUT) / (BFV_FIN - BFV_DEBUT)));
  const pourcent = Math.floor(part * 100);
  $('progres').firstElementChild.style.width = `${part * 100}%`;
  $('progres').setAttribute('aria-valuenow', pourcent);
  $('pourcent').textContent = `${pourcent} %`;

  $('bandeau').hidden = !libre;
  if (libre) {
    confirmer();
    $('delai').textContent = `Verrou dans ${delai(BFV_DEBUT - Date.now())}`;
    $('bascule').textContent = actif === false ? 'Activer' : 'Désactiver';
    $('bascule').classList.toggle('arret', actif !== false);
  }
  $('retrait').hidden = !fini;
  $('alerte').hidden = !alerte;
  $('manque-sites').hidden = sites;
  $('manque-prive').hidden = prive;
  document.body.classList.toggle('sans-sites', !fini && !sites); // rien n'est bloqué : le total seul
  document.body.classList.toggle('fini', fini); // plus de barre : la place sert au retrait
  document.body.classList.toggle('serre', libre && alerte); // bandeau et alerte ensemble
  const hauteur = !verrouille || alerte ? 172 : 204; // graphique plus bas s'il faut de la place
  const total = dessiner(blocages, installe, hauteur);
  $('total').textContent = total;
  $('mot').textContent = total > 1 ? 'blocages' : 'blocage';
  $('aujourdhui').textContent = blocages[bfvJour(Date.now())] || 0;
  // Une fenêtre d'extension ne dépasse pas 600 px : le graphique cède la place, le thème reste visible.
  await document.fonts.ready;
  const trop = document.documentElement.scrollHeight - 600;
  if (trop > 0) dessiner(blocages, installe, Math.max(100, hauteur - Math.ceil(trop * 1.1)));
}

const lire = () => chrome.storage.local.get(['finVerifiee', 'verrou', 'actif', 'installe', 'blocages']).then(afficher);

chrome.storage.local.get('theme').then(({ theme = 'auto' }) => choisir(theme));
lire();
chrome.storage.onChanged.addListener(lire);

// Le délai avance tant que la fenêtre est ouverte ; à minuit le bandeau disparaît.
setInterval(() => {
  if ($('bandeau').hidden) return;
  if (Date.now() >= BFV_DEBUT) lire();
  else $('delai').textContent = `Verrou dans ${delai(BFV_DEBUT - Date.now())}`;
}, 1000);

$('bascule').addEventListener('click', async () => {
  if (!await encoreLibre()) return lire(); // trop tard : plus d'arrêt possible
  const { actif } = await chrome.storage.local.get('actif');
  await chrome.storage.local.set({ actif: actif === false });
});

document.querySelector('fieldset').addEventListener('change', evenement => {
  choisir(evenement.target.value);
  chrome.storage.local.set({ theme: evenement.target.value });
});

// Désinstallation en un geste, avant le 1er janvier ou après la fin (aucune autorisation requise).
function desinstaller(aide) {
  chrome.management.uninstallSelf({ showConfirmDialog: true }).catch(erreur => {
    if (/cancel/i.test(erreur?.message)) return; // « Annuler » dans la boîte de Chrome
    aide.textContent = "Impossible ici : page « Extensions », « Supprimer » (retire d'abord la stratégie s'il y en a une).";
    aide.hidden = false;
    lire(); // la fenêtre reste dans ses 600 px
  });
}

$('retirer').addEventListener('click', () => desinstaller($('aide')));

$('retirer-avant').addEventListener('click', async () => {
  if (!await encoreLibre()) return lire(); // trop tard
  desinstaller($('aide-avant'));
});
