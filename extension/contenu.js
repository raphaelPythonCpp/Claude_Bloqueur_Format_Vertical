// Dans les pages : écran noir, vidéos coupées, entrées Shorts / Reels / Spotlight masquées.
'use strict';

(() => {
  const site = bfvSite(location.hostname);
  if (!site) return;

  const PERIODE = 300; // ms entre deux contrôles

  // Lien vers un Short, sauf dans le texte d'une description ou d'un commentaire.
  const SHORT = 'a[href^="/shorts/"]:not(yt-attributed-string a, yt-formatted-string a, .yt-core-attributed-string a)';
  // Puce et filtre « Shorts » d'une recherche : aucun attribut propre, seul leur texte les désigne.
  const PUCES = 'yt-chip-cloud-chip-renderer, ytm-chip-cloud-chip-renderer, chip-view-model, ytd-search-filter-renderer';

  // Entrées retirées des pages (le reste du site reste utilisable).
  // Un lien Reel qui contient sa vidéo reste affiché : c'est le cache posé sur elle qui le couvre.
  const ENTREES = {
    youtube: [
      'ytd-rich-shelf-renderer[is-shorts]',
      'ytd-rich-section-renderer:has(ytd-rich-shelf-renderer[is-shorts])',
      'ytd-reel-shelf-renderer',
      'ytm-reel-shelf-renderer',
      'ytm-rich-section-renderer:has(ytm-shorts-lockup-view-model, ytm-shorts-lockup-view-model-v2)',
      'grid-shelf-view-model:has(ytm-shorts-lockup-view-model, ytm-shorts-lockup-view-model-v2)',
      'ytm-shorts-lockup-view-model',
      'ytm-shorts-lockup-view-model-v2',
      `ytd-rich-item-renderer:has(${SHORT})`,
      `ytd-video-renderer:has(${SHORT})`,
      `ytd-grid-video-renderer:has(${SHORT})`,
      `ytd-compact-video-renderer:has(${SHORT})`,
      `yt-lockup-view-model:has(${SHORT})`,
      `ytm-video-with-context-renderer:has(${SHORT})`,
      'ytd-guide-entry-renderer:has(a[title="Shorts"])',
      'ytd-mini-guide-entry-renderer:has(a[title="Shorts"])',
      'ytd-mini-guide-entry-renderer[aria-label="Shorts"]',
      'ytm-pivot-bar-item-renderer:has(.pivot-shorts)',
      'yt-tab-shape[tab-title="Shorts"]',
      '[data-bfv-shorts]',
      SHORT
    ],
    instagram: ['a[href^="/reels/"]:not(:has(video))', 'a[href*="/reel/"]:not(:has(video))'],
    facebook: ['a[href*="/reel/"]:not(:has(video))', 'a[href*="/reels/"]:not(:has(video))'],
    snapchat: ['a[href*="/spotlight"]'],
    tiktok: []
  }[site];

  let actif = false;      // le bloqueur tourne dans cette page
  let fini = false;       // fin confirmée : plus jamais rien
  let verrou = false;     // à partir du 1er janvier : impossible à arrêter
  let choix = true;       // avant le 1er janvier : activé ou non dans la petite fenêtre
  let bloque = false;     // l'écran noir couvre la page
  let ecran = null;
  let styleEcran = null;
  let styleEntrees = null;
  let minuterie = 0;
  let observateur = null;
  let signalEnvoye = 0;
  let essai = -Infinity;  // dernière demande de l'heure au serveur
  let police = false;
  let devant = new Set(); // fenêtres et popovers ouverts par le site, au dernier contrôle
  const caches = new Map(); // vidéo masquée dans un fil -> état d'origine

  // ---------- éléments ----------

  function element(balise, classe, texte) {
    const e = document.createElement(balise);
    if (classe) e.className = classe;
    if (texte) e.textContent = texte;
    return e;
  }

  function chargerPolice() {
    if (police) return;
    police = true;
    try {
      // Données binaires : la politique de sécurité du site ne peut pas les refuser.
      for (const [graisse, base64] of Object.entries(BFV_POLICES)) {
        const octets = Uint8Array.from(atob(base64), c => c.charCodeAt(0));
        const face = new FontFace('bfvRoboto', octets, { weight: graisse });
        document.fonts.add(face);
        face.load().catch(() => {});
      }
    } catch { /* police du système à la place */ }
  }

  function message() {
    chargerPolice();
    const [titre, suite] = BFV_MESSAGE;
    const [, debut, mot, signes] = /^(.*\s)(\S+\s)(\S+)$/.exec(titre);
    const bloc = element('div', 'msg');
    const q = element('div', 'q', debut);
    const fin = element('span', 'n', mot);
    fin.append(element('span', 'a', signes));
    q.append(fin);
    const [, corps, dernier] = /^(.*\s)(\S+\s\S+\s\S+)$/.exec(suite);
    const r = element('div', 'r', corps);
    r.append(element('span', 'n', dernier));
    bloc.append(q, r);
    return bloc;
  }

  // Style « One UI » (planche B2), isolé de la page.
  const COMMUN = `
    .msg { box-sizing: border-box; width: 100%; height: 100%; display: flex; flex-direction: column;
      align-items: center; justify-content: center; text-align: center; color: #fff; background: #000;
      font-family: bfvRoboto, Roboto, "Segoe UI", system-ui, sans-serif; font-style: normal;
      letter-spacing: normal; text-transform: none; -webkit-font-smoothing: antialiased; }
    .q { font-weight: 300; line-height: 1.15; }
    .a { color: #3e8ef7; font-weight: 500; }
    .r { font-weight: 400; line-height: 1.5; color: #a5a7ae; }
    .n { white-space: nowrap; }`;

  function creerEcran() {
    const hote = document.createElement('bfv-ecran');
    hote.popover = 'manual'; // couche supérieure : passe devant le plein écran
    hote.setAttribute('role', 'alert');
    const ombre = hote.attachShadow({ mode: 'closed' });
    ombre.append(element('style', '', `
      :host { all: initial !important; display: block !important; position: fixed !important;
        inset: 0 !important; width: 100% !important; height: 100% !important; max-width: none !important;
        max-height: none !important; margin: 0 !important; padding: 0 !important; border: 0 !important;
        overflow: hidden !important; background: #000 !important; z-index: 2147483647 !important;
        visibility: visible !important; opacity: 1 !important; }
      ${COMMUN}
      .msg { padding: 0 40px; gap: clamp(16px, 3vw, 44px); }
      .q { font-size: clamp(26px, 4.6vw, 76px); }
      .r { font-size: clamp(14px, 1.9vw, 30px); }
      @media (orientation: portrait) {
        .msg { justify-content: space-between; padding: 16vh 28px 10vh; }
        .q { font-size: 12.5vw; }
        .r { font-size: clamp(13px, 4.9vw, 34px); }
      }`), message());
    return hote;
  }

  // Petit écran noir posé sur une seule vidéo d'un fil.
  function creerCache() {
    const hote = document.createElement('bfv-cache');
    const ombre = hote.attachShadow({ mode: 'closed' });
    ombre.append(element('style', '', `
      :host { all: initial !important; display: block !important; position: absolute !important;
        inset: 0 !important; z-index: 2147483647 !important; overflow: hidden !important;
        background: #000 !important; visibility: visible !important; container-type: size; }
      ${COMMUN}
      .msg { padding: 0 6cqw; gap: 4cqw; }
      .q { font-size: clamp(13px, 9cqw, 40px); }
      .r { font-size: clamp(10px, 4.5cqw, 20px); }`), message());
    return hote;
  }

  // ---------- vidéos ----------

  const enDirect = v => v.duration === Infinity ||
    !!v.closest('.html5-video-player')?.querySelector('.ytp-time-display.ytp-live');
  // Une vidéo YouTube verticale de 3 minutes au plus est un Short, quelle que soit son adresse.
  // Un direct vertical est couvert aussi.
  const estShort = v => v.videoHeight > v.videoWidth && (v.duration <= 181 || enDirect(v)) && !v.closest('.ad-showing');
  const pageLecteur = () => /^\/(watch|embed\/|v\/|live\/)/.test(location.pathname);

  // Short ouvert dans le lecteur normal (/watch?v=…).
  function shortDeguise() {
    if (site !== 'youtube' || !pageLecteur()) return false;
    // getClientRects : un lecteur Shorts resté dans la page mais retiré de l'affichage ne compte pas.
    return [...document.querySelectorAll('video')].some(v => v.closest('#movie_player, .html5-video-player') &&
      !v.closest('#inline-preview-player') && v.getClientRects().length > 0 && estShort(v));
  }

  // Vidéos verticales à couvrir une par une (Reels dans un fil, mini-lecteur YouTube).
  function aCouvrir(v) {
    if (v.srcObject instanceof MediaStream) return false; // appel ou caméra : jamais touché
    // Format pas encore connu : on attend (mettre en pause maintenant bloquerait les vidéos horizontales).
    if (!v.videoWidth) return false;
    const chemin = location.pathname;
    const verticale = v.videoHeight > v.videoWidth;
    if (site === 'instagram') return verticale && !/^\/(stories|direct|call)(\/|$)/i.test(chemin);
    if (site === 'facebook') return verticale && !/^\/(stories|messages|groupcall|videocall)(\/|$)/i.test(chemin);
    return site === 'youtube' && !pageLecteur() && estShort(v);
  }

  function couvrir(v) {
    let parent = v.parentElement;
    while (parent && getComputedStyle(parent).display === 'contents') parent = parent.parentElement;
    if (!parent) return;
    let etat = caches.get(v);
    if (!etat) {
      etat = { cache: creerCache(), muet: v.muted, visibilite: v.style.visibility, parent: null };
      caches.set(v, etat);
    }
    if (etat.cache.parentElement !== parent) {
      rendrePosition(etat);
      etat.parent = parent;
      etat.position = parent.style.position;
      etat.affichage = parent.style.display;
      const style = getComputedStyle(parent);
      if (style.position === 'static') parent.style.position = 'relative';
      // Un parent « en ligne » (un lien, par exemple) n'a pas la taille de la vidéo.
      if (style.display === 'inline') parent.style.display = 'inline-block';
      parent.append(etat.cache);
    }
    v.style.setProperty('visibility', 'hidden', 'important');
    v.muted = true;
    if (!v.paused) v.pause();
  }

  function rendrePosition(etat) {
    if (!etat.parent) return;
    etat.parent.style.position = etat.position;
    etat.parent.style.display = etat.affichage;
  }

  function decouvrir(v) {
    const etat = caches.get(v);
    if (!etat) return;
    etat.cache.remove();
    rendrePosition(etat);
    v.style.visibility = etat.visibilite;
    v.muted = etat.muet;
    caches.delete(v);
  }

  function couvrirVideos() {
    for (const v of caches.keys()) if (!v.isConnected) decouvrir(v);
    for (const v of document.querySelectorAll('video')) {
      if (!bloque && aCouvrir(v)) couvrir(v); else decouvrir(v);
    }
  }

  function toutArreter() {
    for (const media of document.querySelectorAll('video, audio')) if (!media.paused) media.pause();
    if (document.pictureInPictureElement) document.exitPictureInPicture().catch(() => {});
    if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
  }

  // ---------- écran noir ----------

  // Au service worker : couper (ou rendre) le son de l'onglet et compter les apparitions.
  function signaler(visible, nouveau = false) {
    if (window !== top) return;
    signalEnvoye = performance.now();
    try {
      chrome.runtime.sendMessage({ ecran: visible, nouveau, adresse: location.href }).catch(() => {});
    } catch { /* extension rechargée */ }
  }

  function montrer() {
    const racine = document.documentElement;
    if (!ecran) {
      ecran = creerEcran();
      styleEcran = element('style', '',
        'html { overflow: hidden !important; } body { visibility: hidden !important; }');
    }
    if (!styleEcran.isConnected) racine.append(styleEcran);
    if (!ecran.isConnected) racine.append(ecran);
    // Une fenêtre modale ou un popover ouvert après coup passerait devant : l'écran repasse dessus.
    const ouverts = new Set(document.querySelectorAll('dialog[open], [popover]:popover-open:not(bfv-ecran)'));
    if ([...ouverts].some(e => !devant.has(e)) && ecran.matches(':popover-open')) ecran.hidePopover();
    devant = ouverts;
    if (!ecran.matches(':popover-open')) {
      try { ecran.showPopover(); } catch { /* reste en position fixe */ }
    }
    const nouveau = !bloque;
    bloque = true;
    toutArreter();
    // Répété : après un rechargement, le service worker a pu rendre le son.
    if (nouveau || performance.now() - signalEnvoye >= 1000) signaler(true, nouveau);
  }

  function cacher() {
    ecran?.remove();
    styleEcran?.remove();
    if (bloque) {
      bloque = false;
      signaler(false);
    }
  }

  function controler() {
    if (!actif) return;
    if (bfvAdresseBloquee(location.href) || shortDeguise()) montrer(); else cacher();
    couvrirVideos();
    // En message privé Instagram, les Reels reçus restent visibles (les ouvrir affiche l'écran noir).
    if (ENTREES.length && !(site === 'instagram' && /^\/direct(\/|$)/i.test(location.pathname))) {
      if (site === 'youtube') {
        for (const e of document.querySelectorAll(PUCES)) e.toggleAttribute('data-bfv-shorts', e.textContent.trim() === 'Shorts');
      }
      styleEntrees ??= element('style', '', `${ENTREES.join(',\n')} { display: none !important; }`);
      if (!styleEntrees.isConnected) document.documentElement.append(styleEntrees);
    } else {
      styleEntrees?.remove();
    }
  }

  // Page revenue telle quelle par « retour » : l'écran noir réapparaît.
  function revenu(evenement) {
    if (evenement.persisted && bloque) signaler(true, true);
  }

  function surMedia(evenement) {
    const media = evenement.target;
    if (!actif || !(media instanceof HTMLMediaElement)) return;
    controler(); // d'abord réévaluer : la nouvelle vidéo est peut-être autorisée
    if (bloque && !media.paused) media.pause();
  }

  // ---------- marche / arrêt ----------

  const NAVIGATION = ['popstate', 'hashchange', 'pageshow', 'yt-navigate-finish', 'fullscreenchange'];
  const MEDIA = ['play', 'playing', 'loadedmetadata', 'durationchange', 'resize'];

  function demarrer() {
    if (actif || fini) return;
    actif = true;
    addEventListener('pageshow', revenu, true); // avant les autres : pour compter le retour
    for (const nom of NAVIGATION) addEventListener(nom, controler, true);
    for (const nom of MEDIA) addEventListener(nom, surMedia, true);
    window.navigation?.addEventListener('currententrychange', controler); // changement sans rechargement
    observateur = new MutationObserver(() => {
      if (bloque && (!ecran.isConnected || !styleEcran.isConnected)) montrer();
    });
    observateur.observe(document.documentElement, { childList: true });
    controler();
  }

  function eteindre() {
    if (!actif) return;
    actif = false;
    observateur.disconnect();
    for (const nom of NAVIGATION) removeEventListener(nom, controler, true);
    for (const nom of MEDIA) removeEventListener(nom, surMedia, true);
    removeEventListener('pageshow', revenu, true);
    window.navigation?.removeEventListener('currententrychange', controler);
    cacher();
    styleEntrees?.remove();
    for (const v of [...caches.keys()]) decouvrir(v);
  }

  const appliquer = () => { if (!fini && (verrou || choix)) demarrer(); else eteindre(); };

  function terminer() {
    fini = true;
    clearInterval(minuterie);
    eteindre();
  }

  // ---------- dates ----------

  // Le verrou est mémorisé : reculer l'horloge ensuite ne rouvre pas la période libre.
  function verrouiller() {
    verrou = true;
    try { chrome.storage.local.set({ verrou: true }).catch(() => {}); } catch { /* extension rechargée */ }
    appliquer();
  }

  // Verrou posé par une horloge réglée en avance par erreur : le serveur dit qu'on est avant janvier.
  function deverrouiller() {
    verrou = false;
    try { chrome.storage.local.remove('verrou').catch(() => {}); } catch { /* extension rechargée */ }
    appliquer();
  }

  function heureServeur() {
    essai = performance.now(); // insensible aux changements d'horloge
    return bfvHeureServeur(location.origin);
  }

  // Quand l'horloge du PC pourrait mentir, l'heure du serveur tranche.
  async function verifier() {
    const heure = await heureServeur();
    if (heure >= BFV_FIN) {
      terminer();
      await chrome.storage.local.set({ finVerifiee: heure });
    } else if (heure >= BFV_DEBUT) {
      if (!verrou) verrouiller();
    } else if (heure < BFV_DEBUT && verrou && Date.now() < BFV_DEBUT) {
      deverrouiller();
    }
  }

  function tic() {
    const maintenant = Date.now();
    // Extension désactivée ou retirée avant le 1er janvier : la page redevient normale.
    if (!chrome.runtime?.id && !verrou && maintenant < BFV_DEBUT) return terminer();
    if (!verrou && maintenant >= BFV_DEBUT) verrouiller(); // bascule à minuit, page ouverte comprise
    const attente = performance.now() - essai;
    // Horloge après la fin, ou avant janvier alors que le blocage est arrêté ou déjà verrouillé.
    if (maintenant >= BFV_FIN ? attente >= 10000
      : maintenant < BFV_DEBUT && (verrou || !choix) && attente >= 60000) verifier();
    if (actif) controler();
  }

  const termine = valeur => typeof valeur === 'number' && valeur >= BFV_FIN;

  // Une fin mémorisée alors que l'horloge ne la confirme pas est revérifiée auprès du serveur :
  // écrire la mémoire à la main ne débloque rien.
  async function finConfirmee() {
    if (Date.now() >= BFV_FIN) return true;
    const heure = await heureServeur();
    if (heure >= BFV_FIN) return true;
    // Contredite par le serveur : on l'efface. Serveur injoignable : on reste bloqué.
    if (heure < BFV_FIN) chrome.storage.local.remove('finVerifiee').catch(() => {});
    return false;
  }

  function lancer({ finVerifiee, verrou: memorise, actif: voulu } = {}) {
    choix = voulu !== false;
    if (memorise) verrou = true;
    if (termine(finVerifiee)) {
      if (Date.now() >= BFV_FIN) { terminer(); return; }
      finConfirmee().then(oui => { if (oui) terminer(); }); // bloqué pendant l'attente
    }
    if (!memorise && Date.now() >= BFV_DEBUT) verrouiller();
    appliquer();
    minuterie = setInterval(tic, PERIODE);
    tic();
  }

  // Période verrouillée d'après l'horloge : bloquer tout de suite, sans attendre la mémoire.
  if (Date.now() >= BFV_DEBUT && Date.now() < BFV_FIN) {
    verrou = true;
    demarrer();
  }

  chrome.storage.local.get(['finVerifiee', 'verrou', 'actif']).then(lancer, () => lancer());

  chrome.storage.onChanged.addListener(changements => {
    if (termine(changements.finVerifiee?.newValue)) {
      finConfirmee().then(oui => { if (oui) terminer(); });
      return;
    }
    if (changements.verrou) verrou = !!changements.verrou.newValue || Date.now() >= BFV_DEBUT;
    if (changements.actif) choix = changements.actif.newValue !== false;
    if (changements.verrou || changements.actif) appliquer();
  });
})();
