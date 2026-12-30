// En arrière-plan : verrou du 1er janvier, son de l'onglet coupé sous l'écran noir, nombre de blocages
// par jour, et alerte si l'extension est mal activée. Tout reste dans le navigateur, rien n'est envoyé.
'use strict';

importScripts('regles.js');

const SITES = chrome.runtime.getManifest().content_scripts[0].matches;

// ---------- verrou ----------

// Mémorisé à minuit même sans site ouvert, puis à chaque réveil : une horloge reculée ensuite
// ne rouvre pas la période libre.
function noterVerrou() {
  if (Date.now() >= BFV_DEBUT) chrome.storage.local.set({ verrou: true });
  else chrome.alarms.create('verrou', { when: BFV_DEBUT });
}
chrome.alarms.onAlarm.addListener(noterVerrou);
chrome.runtime.onStartup.addListener(noterVerrou); // réveille l'extension au démarrage du navigateur
noterVerrou();

// ---------- son ----------

// Un son coupé par l'utilisateur n'est jamais rétabli : seulement celui coupé par l'extension.
const coupeParNous = onglet => onglet.mutedInfo?.muted && onglet.mutedInfo.extensionId === chrome.runtime.id;
const files = new Map(); // onglet -> dernière demande (traitées dans l'ordre)

function regler(id, couper) {
  files.set(id, (files.get(id) || Promise.resolve()).then(async () => {
    const onglet = await chrome.tabs.get(id);
    if (couper ? !onglet.mutedInfo?.muted : coupeParNous(onglet)) await chrome.tabs.update(id, { muted: couper });
  }).catch(() => {}));
}

// Nouvelle page dans l'onglet : on rend le son ; la page le recoupe si elle est bloquée.
chrome.tabs.onUpdated.addListener((id, changement, onglet) => {
  if (changement.status === 'loading' && coupeParNous(onglet)) {
    chrome.tabs.update(id, { muted: false }).catch(() => {});
  }
});

// ---------- compteur ----------

const ecrans = new Map(); // onglet -> dernier écran noir signalé
let ecriture = Promise.resolve();

function compter() {
  ecriture = ecriture.then(async () => {
    const { blocages = {} } = await chrome.storage.local.get('blocages');
    const jour = bfvJour(Date.now());
    blocages[jour] = (blocages[jour] || 0) + 1;
    await chrome.storage.local.set({ blocages });
  }).catch(() => {});
}

// Une apparition compte une seule fois, même si la page se recharge ou se redirige sous l'écran noir.
function noter(id, { ecran, nouveau, adresse }) {
  const avant = ecrans.get(id);
  if (!ecran) {
    if (avant) avant.visible = false;
    return;
  }
  const instant = performance.now();
  const site = bfvSite(new URL(adresse).hostname); // tiktok.com et www.tiktok.com : le même
  const meme = avant && (
    (avant.visible && avant.site === site && instant - avant.vu < 2500) ||
    (avant.adresse === adresse && instant - avant.vu < 1000));
  if (nouveau && !meme) {
    if (Date.now() < BFV_FIN) compter();
    else setTimeout(async () => { // laisse le temps de vérifier la fin : rien n'est compté après elle
      if (!(await chrome.storage.local.get('finVerifiee')).finVerifiee) compter();
    }, 5000);
  }
  ecrans.set(id, { adresse, site, vu: instant, visible: true });
}

chrome.tabs.onRemoved.addListener(id => { ecrans.delete(id); files.delete(id); });

chrome.runtime.onMessage.addListener((message, expediteur) => {
  if (typeof message?.ecran !== 'boolean' || !expediteur.tab || expediteur.frameId !== 0) return;
  regler(expediteur.tab.id, message.ecran);
  noter(expediteur.tab.id, message);
});

// ---------- alerte si mal activé ----------

// Pastille « ! » sur l'icône : accès aux sites limité, ou navigation privée non couverte.
async function surveiller() {
  const complet = await chrome.permissions.contains({ origins: SITES }) &&
    await chrome.extension.isAllowedIncognitoAccess();
  const { finVerifiee } = await chrome.storage.local.get('finVerifiee');
  await chrome.action.setBadgeBackgroundColor({ color: '#b3261e' });
  await chrome.action.setBadgeText({ text: complet || finVerifiee ? '' : '!' });
}
chrome.permissions.onAdded.addListener(surveiller);
chrome.permissions.onRemoved.addListener(surveiller);
surveiller();

// ---------- installation ----------

// Pages d'appel et de messagerie : jamais rechargées, pour ne rien couper.
const APPELS = /^https?:\/\/(web\.snapchat\.com|([^/]+\.)?snapchat\.com\/web|([^/]+\.)?(facebook|instagram)\.com\/(call|groupcall|videocall|messages|messenger_call|direct)([/?#]|$))/i;

chrome.runtime.onInstalled.addListener(async ({ reason }) => {
  const { installe } = await chrome.storage.local.get('installe');
  if (!installe) await chrome.storage.local.set({ installe: Date.now() }); // départ du graphique
  if (reason !== 'install' && reason !== 'update') return;
  // Les onglets déjà ouverts sur ces sites sont rechargés : le blocage s'applique tout de suite.
  for (const onglet of await chrome.tabs.query({ url: SITES })) {
    if (!APPELS.test(onglet.url)) chrome.tabs.reload(onglet.id);
  }
});
