"""Essais réels de l'extension dans un Chromium sans écran.

Les sites sont de fausses pages servies localement aux vrais noms d'hôte (par interception) : aucune
requête ne sort de la machine. Rien n'est écrit dans le projet.

Lancement (Linux, depuis n'importe où) :
  O=<dossier des outils de test>
  PYTHONDONTWRITEBYTECODE=1 PYTHONPATH=$O/py PLAYWRIGHT_BROWSERS_PATH=$O/browsers \
      python3 test_extension.py [--captures DOSSIER] [--seulement corrections]

Il faut Playwright pour Python et Pillow.
"""
import argparse
import base64
import datetime as dt
import glob
import io
import json
import math
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import time
import wave
from email.utils import format_datetime
from urllib.parse import parse_qs, urlparse

from PIL import Image, ImageDraw
from playwright.sync_api import sync_playwright

EXTENSION = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "extension"))
PARIS_ETE = dt.timezone(dt.timedelta(hours=2))
PARIS_HIVER = dt.timezone(dt.timedelta(hours=1))
DEBUT = dt.datetime(2027, 1, 1, tzinfo=PARIS_HIVER)
FIN = dt.datetime(2027, 6, 1, tzinfo=PARIS_ETE)
PRINCIPAL = dt.datetime(2027, 1, 10, 12, 0, tzinfo=PARIS_HIVER)  # heure simulée de la session principale
LANCEMENT = time.time()
MESSAGE = ["À quoi tu joues ?!?", "Tu n'as rien à chercher ici !"]
PROCESSUS = time.monotonic()

echecs, reussis = [], []


def maintenant():
    """Heure simulée (secondes) de la session principale."""
    return PRINCIPAL.timestamp() + (time.time() - LANCEMENT)


def jour_simule(avant=0):
    return (PRINCIPAL.date() - dt.timedelta(days=avant)).isoformat()


def verifier(condition, nom, detail=""):
    (reussis if condition else echecs).append(nom)
    print(("  ok   " if condition else "  ECHEC ") + nom + ("" if condition or not detail else "  -> %s" % (detail,)),
          flush=True)


def titre(texte):
    print("\n== " + texte, flush=True)


# ---------------------------------------------------------------- médias factices

def ffmpeg():
    base = os.environ.get("PLAYWRIGHT_BROWSERS_PATH") or os.path.expanduser("~/.cache/ms-playwright")
    trouves = glob.glob(os.path.join(base, "ffmpeg-*", "ffmpeg*"))
    return trouves[0]


def video(dossier, nom, largeur, hauteur, secondes):
    images = io.BytesIO()
    for i in range(secondes):
        image = Image.new("RGB", (largeur, hauteur), (200, 40 + i % 200, 40))
        ImageDraw.Draw(image).rectangle([10, 10, 30 + i % 50, 40], fill=(255, 255, 255))
        image.save(images, "JPEG")
    chemin = os.path.join(dossier, nom + ".webm")
    subprocess.run([ffmpeg(), "-loglevel", "error", "-y", "-f", "image2pipe", "-framerate", "1", "-c:v", "mjpeg",
                    "-i", "pipe:0", "-c:v", "libvpx-vp9", "-b:v", "60k", chemin], input=images.getvalue(), check=True)
    with open(chemin, "rb") as f:
        return f.read()


def son():
    tampon = io.BytesIO()
    with wave.open(tampon, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(8000)
        w.writeframes(b"".join(struct.pack("<h", int(8000 * math.sin(i / 3))) for i in range(8000 * 3)))
    return tampon.getvalue()


# ---------------------------------------------------------------- fausses pages

SCRIPT = """
<script>
  window.lecture = () => Promise.all([...document.querySelectorAll('video,audio')].map(m => m.play().catch(() => {})));
  window.source = nom => { const v = document.querySelector('#movie_player video'); v.src = '/' + nom + '.webm';
                           return v.play().catch(() => {}); };
  addEventListener('keydown', e => {
    if (e.key === 'f') document.documentElement.requestFullscreen().catch(() => {});
  });
</script>"""


def media(nom, attributs=""):
    return '<video %s src="/%s.webm" autoplay loop playsinline width="200"></video>' % (attributs, nom)


def page(url):
    u = urlparse(url)
    hote, chemin, q = u.hostname, u.path, parse_qs(u.query)
    v = q.get("v", ["large"])[0]
    corps = "<h1 id='titre'>CONTENU</h1><audio src='/son.wav' autoplay loop></audio>"
    if "youtube" in hote:
        if chemin in ("/", "/results"):
            corps += """
            <ytd-guide-entry-renderer id="nav-shorts"><a title="Shorts">Shorts</a></ytd-guide-entry-renderer>
            <ytd-guide-entry-renderer id="nav-accueil"><a title="Accueil">Accueil</a></ytd-guide-entry-renderer>
            <ytd-rich-section-renderer id="etagere"><ytd-rich-shelf-renderer is-shorts>Shorts</ytd-rich-shelf-renderer>
            </ytd-rich-section-renderer>
            <ytd-rich-section-renderer id="section-normale"><ytd-rich-shelf-renderer>Actus</ytd-rich-shelf-renderer>
            </ytd-rich-section-renderer>
            <ytd-reel-shelf-renderer id="reel">Shorts</ytd-reel-shelf-renderer>
            <grid-shelf-view-model id="grille"><ytm-shorts-lockup-view-model-v2>s</ytm-shorts-lockup-view-model-v2>
            </grid-shelf-view-model>
            <ytd-rich-item-renderer id="item-short"><a href="/shorts/zz">court</a></ytd-rich-item-renderer>
            <ytd-video-renderer id="resultat-short"><a href="/shorts/zz">court</a></ytd-video-renderer>
            <ytd-rich-item-renderer id="item-long"><a href="/watch?v=large">longue</a></ytd-rich-item-renderer>
            <yt-tab-shape id="onglet" tab-title="Shorts">Shorts</yt-tab-shape>
            <a id="lien-short" href="/shorts/abc">un short</a>
            <ytd-search-header-renderer>
              <yt-chip-cloud-chip-renderer id="puce-tout"><chip-shape><button><div class="ytChipShapeText">Tout</div>
              </button></chip-shape></yt-chip-cloud-chip-renderer>
              <yt-chip-cloud-chip-renderer id="puce-shorts"><chip-shape><button><div class="ytChipShapeText">Shorts</div>
              </button></chip-shape></yt-chip-cloud-chip-renderer>
            </ytd-search-header-renderer>
            <ytd-search-filter-renderer id="filtre-videos"> Vidéos </ytd-search-filter-renderer>
            <ytd-search-filter-renderer id="filtre-shorts"> Shorts </ytd-search-filter-renderer>
            <ytd-text-inline-expander><yt-attributed-string><span class="ytAttributedStringHost">Voir
              <a id="lien-description" href="/shorts/abc">ce short</a></span></yt-attributed-string>
            </ytd-text-inline-expander>
            <ytd-comment-view-model><yt-attributed-string><a id="lien-commentaire" href="/shorts/abc">là</a>
            </yt-attributed-string></ytd-comment-view-model>
            <ytd-rich-item-renderer id="publication"><yt-formatted-string>Texte
              <a href="/shorts/abc">lien</a></yt-formatted-string></ytd-rich-item-renderer>"""
        else:
            corps += "<div id='movie_player' class='html5-video-player'>%s</div>" % media(
                v, "class='html5-main-video'")
            if "direct" in q:  # lecteur en direct : YouTube marque l'affichage de l'heure
                corps = corps.replace("html5-video-player'>", "html5-video-player'><div class='ytp-time-display ytp-live'></div>")
            if "cache" in q:  # lecteur Shorts resté dans la page, mais plus affiché
                corps += ("<ytd-shorts style='display:none'><div class='html5-video-player'>%s</div></ytd-shorts>"
                          % media("court", "class='html5-main-video'"))
    elif "instagram" in hote:
        corps += """<a id="nav-reels" href="/reels/">Reels</a> <a id="nav-profil" href="/moi/">Profil</a>"""
        if chemin == "/liens":  # Reels dont la vidéo est à l'intérieur du lien
            corps += """
            <a id="lien-reel" href="/quelquun/reel/XyZ/"><div id="c-lien">%s</div></a>
            <a id="lien-direct" href="/reel/abc/">%s</a>
            <a id="lien-horiz" href="/reel/ghi/"><div>%s</div></a>
            <a id="vignette" href="/reel/def/"><img width="90" height="160" alt="vignette"></a>""" % (
                media("court", "id='dans-lien'"), media("court", "id='direct'"), media("large", "id='large-lien'"))
        if chemin == "/direct/r/":
            corps += "<a id='recu' href='/reel/abc/'>reel reçu</a>"
        if chemin == "/tot":  # le site lance la lecture avant de connaître le format
            corps += """<div id="ici"></div><script>
              const h = document.createElement('video'); h.id = 'tot'; h.src = '/large.webm'; h.loop = true;
              document.getElementById('ici').append(h);
              h.play().then(() => window.lance = 'oui', e => window.lance = e.name);
            </script>"""
        elif chemin == "/liens":
            pass
        elif chemin == "/fil":
            corps += """
            <article><div id="c-vert">%s</div></article>
            <article><div id="c-horiz">%s</div></article>
            <div id="c-camera"><video id="camera" autoplay muted width="120"></video></div>
            <canvas id="toile" width="90" height="160"></canvas>
            <script>
              const t = document.getElementById('toile').getContext('2d');
              setInterval(() => { t.fillStyle = '#0a0'; t.fillRect(0, 0, 90, 160); }, 100);
              const c = document.getElementById('camera');
              c.srcObject = document.getElementById('toile').captureStream(10); c.play();
            </script>""" % (media("court", "id='vert'"), media("large", "id='horiz'"))
        else:
            corps += "<div>%s</div>" % media("court", "id='vert'")
    elif "facebook" in hote:
        corps += """
        <div role="article" id="a-reel"><a id="lien-reel" href="https://www.facebook.com/reel/1"><div>%s</div></a></div>
        <div role="article" id="a-texte"><div dir="auto">Voir <a href="https://www.facebook.com/reel/5/">ce lien</a></div>
          <div>%s</div></div>
        <div role="article" id="a-horiz"><div>%s</div></div>
        <div role="article" id="a-vert"><div>%s</div></div>
        <div role="article" id="a-comm"><div>%s</div>
          <div role="article"><a href="https://www.facebook.com/reel/2">en commentaire</a></div></div>""" % (
            media("court", "id='reel'"), media("large", "id='texte'"), media("large", "id='horiz'"),
            media("court", "id='vert'"),
            media("large", "id='comm'"))
    elif "snapchat" in hote and chemin == "/@nasa":  # profil : l'onglet Spotlight n'ajoute que « #spotlight »
        corps += """<button id="onglet-spotlight" role="tab"
            onclick="history.pushState({}, '', '#spotlight')">Spotlight</button><div>%s</div>""" % media("large")
    else:
        corps += "<div>%s</div>" % media("court", "id='vert'")
    return ("<!DOCTYPE html><html><head><meta charset='utf-8'><title>faux</title></head>"
            "<body style='background:#fff;margin:8px'>%s%s</body></html>" % (corps, SCRIPT))


PAGE_TIERCE = """<!DOCTYPE html><meta charset="utf-8"><h1>Article</h1>
<iframe name="tiktok" width="300" height="420" src="https://www.tiktok.com/embed/v2/1"></iframe>
<iframe name="ytcourt" width="300" height="420" src="https://www.youtube.com/embed/x?v=court"></iframe>
<iframe name="ytlong" width="420" height="300" src="https://www.youtube.com/embed/x?v=large"></iframe>
<iframe name="reel" width="300" height="420" src="https://www.facebook.com/plugins/video.php?href=https%3A%2F%2Fwww.facebook.com%2Freel%2F1"></iframe>"""


class Serveur:
    def __init__(self, fichiers):
        self.fichiers = fichiers
        self.date = None          # date annoncée par le « serveur » ; None = heure réelle
        self.sans_date = False
        self.hors_ligne = False
        self.verifications = []   # requêtes HEAD robots.txt

    def repondre(self, route):
        requete = route.request
        u = urlparse(requete.url)
        if u.path == "/robots.txt" and requete.method == "HEAD":
            self.verifications.append(requete.url)
            if self.hors_ligne:
                return route.abort()
            entetes = {"content-type": "text/plain"}
            if not self.sans_date:
                date = self.date or dt.datetime.now(dt.timezone.utc)
                entetes["date"] = format_datetime(date.astimezone(dt.timezone.utc), usegmt=True)
            return route.fulfill(status=200, headers=entetes, body="")
        nom = u.path.rsplit("/", 1)[-1]
        if nom in self.fichiers:
            return route.fulfill(status=200, body=self.fichiers[nom],
                                 headers={"content-type": "video/webm" if nom.endswith("webm") else "audio/wav"})
        if u.hostname == "exemple.org":
            corps = PAGE_TIERCE if u.path == "/tiers" else "<!DOCTYPE html><h1>ailleurs</h1>"
            return route.fulfill(status=200, content_type="text/html; charset=utf-8", body=corps)
        entetes = {"content-type": "text/html; charset=utf-8"}
        if "csp" in u.path:
            entetes["content-security-policy"] = (
                "default-src 'none'; script-src 'unsafe-inline'; media-src *; style-src 'none'; "
                "font-src 'none'; connect-src 'none'; require-trusted-types-for 'script'")
        return route.fulfill(status=200, headers=entetes, body=page(requete.url))


# ---------------------------------------------------------------- navigateur

copies = 0


def copie_horloge(dossier, nom, instant):
    """Copie de l'extension dont l'horloge (celle du « PC ») est décalée, pour simuler une date.

    Le dossier dépend du nom seul : même nom, même identifiant d'extension, donc même mémoire.
    """
    copie = os.path.join(dossier, "ext-" + nom)
    shutil.rmtree(copie, ignore_errors=True)
    shutil.copytree(EXTENSION, copie)
    decalage = int((instant.timestamp() - time.time()) * 1000)
    with open(os.path.join(copie, "horloge.js"), "w") as f:
        f.write("""{ const d = %d, vraie = Date.now.bind(Date);
Date.now = () => vraie() + d;
// Les alarmes suivent la même horloge simulée.
if (globalThis.chrome?.alarms) {
  const creer = chrome.alarms.create.bind(chrome.alarms);
  chrome.alarms.create = (nom, i) => creer(nom, i.when ? { ...i, when: i.when - d } : i);
} }
""" % decalage)

    def modifier(nom, avant, apres):
        with open(os.path.join(copie, nom), encoding="utf-8") as f:
            texte = f.read()
        assert avant in texte, (nom, avant)
        with open(os.path.join(copie, nom), "w", encoding="utf-8") as f:
            f.write(texte.replace(avant, apres, 1))

    global copies
    copies += 1  # nouvelle version à chaque copie : Chrome ne réutilise pas le service worker précédent
    modifier("manifest.json", '"version": "1.0"', '"version": "1.0.%d"' % copies)
    modifier("manifest.json", '"js": ["regles.js"', '"js": ["horloge.js", "regles.js"')
    modifier("fond.js", "importScripts('regles.js');", "importScripts('horloge.js', 'regles.js');")
    modifier("fenetre.html", '<script src="regles.js">', '<script src="horloge.js"></script><script src="regles.js">')
    return copie


class Navigateur:
    def __init__(self, p, serveur, profil, extension=EXTENSION, schema="light", prive=True, retour_cache=False):
        self.serveur = serveur
        self.erreurs = []
        self.ctx = p.chromium.launch_persistent_context(
            profil, channel="chromium", headless=True, viewport={"width": 1200, "height": 750},
            locale="fr-FR", timezone_id="Europe/Paris", color_scheme=schema,
            ignore_default_args=["--disable-back-forward-cache"] if retour_cache else None,
            args=["--disable-extensions-except=" + extension, "--load-extension=" + extension,
                  "--autoplay-policy=no-user-gesture-required", "--host-resolver-rules=MAP * ~NOTFOUND"])
        self.ctx.route(re.compile(r"^https?://"), serveur.repondre)
        self.sw = self.ctx.service_workers[0] if self.ctx.service_workers else self.ctx.wait_for_event("serviceworker")
        self.id = self.sw.url.split("/")[2]
        self.attendre(lambda: self.stockage().get("installe"), 10)
        if prive:  # l'étape « Autoriser en navigation privée » de l'installation
            self.regler_extension({"incognitoAccess": True})
        self.sw.on("console", lambda m: m.type == "error" and self.erreurs.append("sw: " + m.text))
        self.page = self.ctx.pages[0]
        self.page.on("pageerror", lambda e: self.erreurs.append("page: %s" % e))

    def regler_extension(self, reglage, recharger=False):
        """Ce que fait l'utilisateur sur la page « Extensions »."""
        ext = self.ctx.new_page()
        ext.goto("chrome://extensions/")
        ext.evaluate("""([id, reglage, recharger]) => new Promise(fin => {
            const p = chrome.developerPrivate;
            // Une extension non empaquetée exige le mode développeur, sinon elle se désactive en redémarrant.
            p.updateProfileConfiguration({inDeveloperMode: true}, () => recharger
                ? p.reload(id, {failQuietly: true}, () => fin())
                : p.updateExtensionConfiguration({extensionId: id, ...reglage}, () => fin()));
        })""", [self.id, reglage, recharger])
        ext.wait_for_timeout(2000)
        self.sw = [w for w in self.ctx.service_workers if w.url.startswith("chrome-extension://" + self.id)][-1]
        ext.close()

    def aller(self, url, attente=0.45):
        self.page.goto(url)
        self.page.wait_for_timeout(int(attente * 1000))

    def pause(self, secondes):
        self.page.wait_for_timeout(int(secondes * 1000))

    def attendre(self, condition, delai=5):
        fin = time.time() + delai
        while True:
            valeur = condition()
            if valeur or time.time() > fin:
                return valeur
            if self.ctx.pages:
                self.ctx.pages[0].wait_for_timeout(100)

    def stockage(self):
        return self.sw.evaluate("() => chrome.storage.local.get(null)")

    def total(self):
        return sum(self.stockage().get("blocages", {}).values())

    def son_coupe(self):
        self.page.bring_to_front()
        return self.sw.evaluate("async () => (await chrome.tabs.query({active: true}))[0].mutedInfo.muted")

    def fermer(self):
        self.ctx.close()


def noir(cible):
    """L'écran noir est-il devant tout, et le corps de la page caché ?"""
    return cible.evaluate("""() => {
      const e = document.elementFromPoint(innerWidth / 2, innerHeight / 2);
      return !!e && e.tagName === 'BFV-ECRAN' &&
             (!document.body || getComputedStyle(document.body).visibility === 'hidden');
    }""")


def libre(cible):
    return cible.evaluate("""() => !document.querySelector('bfv-ecran') &&
                              getComputedStyle(document.body).visibility === 'visible'""")


def tout_arrete(cible):
    return cible.evaluate("() => [...document.querySelectorAll('video,audio')].every(m => m.paused)")


def joue(cible):
    return cible.evaluate("() => [...document.querySelectorAll('video,audio')].every(m => !m.paused)")


def ombre(page_, balise, fonction):
    """Exécute une fonction sur la racine fantôme (fermée) d'un élément de l'extension."""
    cdp = page_.context.new_cdp_session(page_)
    racine = cdp.send("DOM.getDocument", {"depth": -1, "pierce": True})["root"]

    def chercher(noeud):
        if noeud["nodeName"] == balise.upper() and noeud.get("shadowRoots"):
            return noeud["shadowRoots"][0]
        for enfant in noeud.get("children", []):
            trouve = chercher(enfant)
            if trouve:
                return trouve

    fantome = chercher(racine)
    if not fantome:
        return None
    objet = cdp.send("DOM.resolveNode", {"backendNodeId": fantome["backendNodeId"]})["object"]["objectId"]
    resultat = cdp.send("Runtime.callFunctionOn",
                        {"objectId": objet, "functionDeclaration": fonction, "returnByValue": True})
    cdp.detach()
    return resultat["result"].get("value")


LIRE_ECRAN = """function () {
  const s = e => getComputedStyle(this.querySelector(e));
  return { lignes: [this.querySelector('.q').textContent, this.querySelector('.r').textContent],
           bleu: s('.a').color, gris: s('.r').color, fond: s('.msg').backgroundColor,
           police: s('.q').fontFamily, taille: parseFloat(s('.q').fontSize),
           boutons: this.querySelectorAll('button, a, input').length };
}"""


def part_noire(image):
    pixels = list(image.convert("RGB").resize((300, 190)).getdata())
    return sum(1 for r, g, b in pixels if max(r, g, b) < 12) / len(pixels)


# ---------------------------------------------------------------- essais

def adresses(n):
    titre("Adresses bloquées : écran noir, lecture et son coupés")
    bloquees = [
        "https://www.youtube.com/shorts/abc?v=court",
        "https://m.youtube.com/shorts/abc?v=court",
        "https://youtube.com/shorts",
        "https://www.youtube.com/@chaine/shorts?v=court",
        "https://www.youtube.com/hashtag/foot/shorts?v=court",
        "https://www.instagram.com/reels/",
        "https://www.instagram.com/reel/C1a2b3/",
        "https://www.instagram.com/quelquun/reel/C1a2b3/",
        "https://www.instagram.com/quelquun/reels/",
        "https://www.facebook.com/reel/123456",
        "https://m.facebook.com/reels/",
        "https://web.facebook.com/share/r/abc/",
        "https://www.facebook.com/profile.php?id=1&sk=reels_tab",
        "https://www.tiktok.com/",
        "https://www.tiktok.com/@quelquun/video/1",
        "https://vm.tiktok.com/ZM123/",
        "https://www.tiktok.com./foryou",
        "https://www.snapchat.com/spotlight",
        "https://www.snapchat.com/spotlight/W7_abc",
        "https://www.snapchat.com/@quelquun/spotlight/W7_abc",
        "http://www.youtube.com/shorts/abc?v=court",
        "https://www.youtube.com/c/NASA/shorts?v=court",
        "https://www.youtube.com/MrBeast/shorts?v=court",
        "https://www.snapchat.com/@quelquun#spotlight",
    ]
    for url in bloquees:
        n.aller(url)
        etat = (noir(n.page), tout_arrete(n.page), n.attendre(n.son_coupe, 3))
        verifier(all(etat), "bloqué " + url, "noir/arrêt/muet = %s" % (etat,))

    titre("Adresses autorisées : rien ne change")
    for url in ["https://www.youtube.com/", "https://www.youtube.com/watch?v=large",
                "https://www.youtube.com/watch?v=long", "https://www.youtube.com/results?search_query=shorts",
                "https://m.youtube.com/watch?v=large", "https://www.instagram.com/",
                "https://www.instagram.com/quelquun/", "https://www.facebook.com/", "https://www.snapchat.com/"]:
        n.aller(url, 0.9)
        verifier(libre(n.page) and not n.son_coupe(), "libre " + url)
    for url in ["https://www.youtube.com/creators/create/shorts/", "https://www.youtube.com/hashtag/shorts",
                "https://www.youtube.com/c/shorts", "https://www.instagram.com/explore/tags/reels/",
                "https://help.instagram.com/reels/", "https://www.facebook.com/help/reels",
                "https://www.facebook.com/business/reels", "https://www.facebook.com/groups/reels/"]:
        n.aller(url, 0.6)
        verifier(libre(n.page) and not n.son_coupe(), "pas de faux blocage " + url)
    n.aller("https://www.youtube.com/watch?v=large", 0.9)
    verifier(joue(n.page), "vidéo longue horizontale : lecture normale")
    verifier(not n.serveur.verifications, "blocage en marche : aucune requête ajoutée par l'extension",
             n.serveur.verifications)


def ecran(n, captures):
    titre("Contenu de l'écran noir (planche B2)")
    n.aller("https://www.youtube.com/shorts/abc?v=court", 0.8)
    lu = ombre(n.page, "bfv-ecran", LIRE_ECRAN)
    verifier(lu and lu["lignes"] == MESSAGE, "texte exact sur deux lignes", lu)
    verifier(lu and lu["bleu"] == "rgb(62, 142, 247)" and lu["gris"] == "rgb(165, 167, 174)"
             and lu["fond"] == "rgb(0, 0, 0)", "couleurs B2", lu)
    verifier(lu and lu["boutons"] == 0, "aucun bouton ni lien sur l'écran noir")
    verifier(n.page.evaluate("[...document.fonts].filter(f => f.family === 'bfvRoboto' && f.status === 'loaded').length")
             >= 2, "police Roboto chargée")
    image = Image.open(io.BytesIO(n.page.screenshot()))
    verifier(part_noire(image) > 0.95, "capture : écran noir", part_noire(image))
    if captures:
        image.save(os.path.join(captures, "ecran_pc.png"))
    n.page.set_viewport_size({"width": 390, "height": 800})
    n.pause(0.4)
    if captures:
        n.page.screenshot(path=os.path.join(captures, "ecran_etroit.png"))
    verifier(noir(n.page), "fenêtre étroite : toujours couvert")
    n.page.set_viewport_size({"width": 1200, "height": 750})

    titre("Résistance dans la page")
    n.aller("https://www.youtube.com/shorts/abc?v=court")
    n.page.evaluate("lecture()")
    n.pause(0.3)
    verifier(tout_arrete(n.page), "la page relance la lecture : recoupée")
    n.page.evaluate("document.querySelector('bfv-ecran').remove()")
    n.pause(0.1)
    verifier(noir(n.page), "écran retiré du DOM : revient")
    n.page.evaluate("[...document.querySelectorAll('html > style')].forEach(s => s.remove())")
    n.pause(0.5)
    verifier(noir(n.page), "styles retirés : reviennent")
    n.page.evaluate("document.querySelector('bfv-ecran').hidePopover()")
    n.pause(0.5)
    verifier(n.page.evaluate("document.querySelector('bfv-ecran').matches(':popover-open')"),
             "écran replié par la page : redéployé")
    n.page.evaluate("""() => { const s = document.createElement('style');
        s.textContent = 'bfv-ecran{display:none!important;opacity:0!important;width:0!important}';
        document.head.append(s); }""")
    n.pause(0.3)
    verifier(noir(n.page), "CSS hostile de la page : sans effet")
    n.page.evaluate("""() => { const d = document.createElement('div');
        d.style = 'position:fixed;inset:0;z-index:2147483647;background:red;visibility:visible';
        document.documentElement.append(d); }""")
    n.pause(0.3)
    verifier(noir(n.page), "élément de la page au z-index maximal : reste dessous")
    for tour in ("première", "seconde"):
        n.page.evaluate("""() => { const d = document.createElement('dialog'), p = document.createElement('div');
            d.style.cssText = p.style.cssText = 'visibility:visible;width:600px;height:400px;background:#f00';
            p.popover = 'manual';
            document.body.append(d, p); d.showModal(); p.showPopover(); }""")
        n.pause(0.7)
        image = Image.open(io.BytesIO(n.page.screenshot()))
        verifier(part_noire(image) > 0.95, "fenêtre modale et popover du site (%s fois) : restent dessous" % tour,
                 part_noire(image))
        n.page.evaluate("document.querySelectorAll('dialog, div[popover]').forEach(e => e.remove())")
        n.pause(0.4)
    n.page.keyboard.press("f")
    n.pause(0.8)
    verifier(n.page.evaluate("!document.fullscreenElement") and noir(n.page), "plein écran demandé : annulé")

    titre("Site à politique de sécurité stricte (CSP, Trusted Types)")
    n.aller("https://www.youtube.com/shorts/csp?v=court", 0.8)
    lu = ombre(n.page, "bfv-ecran", LIRE_ECRAN)
    image = Image.open(io.BytesIO(n.page.screenshot()))
    verifier(noir(n.page) and lu and lu["bleu"] == "rgb(62, 142, 247)" and lu["taille"] > 30,
             "écran stylé malgré la CSP", lu)
    verifier(part_noire(image) > 0.95, "capture CSP : écran noir", part_noire(image))


def navigation(n):
    titre("Navigation sans rechargement, retour, autre adresse")
    n.aller("https://www.youtube.com/", 0.6)
    marque = n.page.evaluate("window.marque = Math.random()")
    immediat = n.page.evaluate("""() => { history.pushState({}, '', '/shorts/abc');
                                          return !!document.querySelector('bfv-ecran'); }""")
    verifier(immediat, "pushState vers un Short : couvert immédiatement")
    n.pause(0.3)
    verifier(noir(n.page) and n.attendre(n.son_coupe, 3) and tout_arrete(n.page), "Short (sans rechargement) : noir et muet")
    n.page.go_back()
    n.pause(0.6)
    verifier(libre(n.page) and not n.son_coupe(), "retour : écran retiré, son rendu")
    verifier(n.page.evaluate("window.marque") == marque, "retour sans rechargement de la page")
    n.page.go_forward()
    n.pause(0.4)
    verifier(noir(n.page), "avancer : de nouveau couvert")
    n.page.evaluate("history.replaceState({}, '', '/watch?v=large')")
    n.pause(0.4)
    verifier(libre(n.page) and not n.son_coupe(), "replaceState vers une vidéo longue : libéré")
    n.page.evaluate("lecture()")
    n.pause(0.3)
    verifier(joue(n.page), "lecture possible après libération")

    n.aller("https://www.instagram.com/")
    n.page.evaluate("history.pushState({}, '', '/reels/abc/')")
    n.pause(0.3)
    verifier(noir(n.page), "Instagram : passage aux Reels sans rechargement")
    n.aller("https://exemple.org/")
    verifier(not n.attendre(lambda: not n.son_coupe(), 3) is False and not n.son_coupe(),
             "autre adresse (barre d'adresse) : son rendu")
    n.page.go_back()
    n.pause(0.8)
    verifier(noir(n.page) and n.attendre(n.son_coupe, 3), "retour vers les Reels : couvert et muet")
    n.aller("https://www.youtube.com/")
    n.aller("https://www.tiktok.com/")
    n.page.go_back()
    n.pause(0.8)
    verifier(libre(n.page) and not n.son_coupe(), "retour arrière depuis TikTok : YouTube utilisable et audible")
    n.page.go_forward()
    n.pause(0.8)
    verifier(noir(n.page), "avancer vers TikTok : couvert")

    titre("Short ouvert dans le lecteur normal (/watch) et vidéos longues")
    n.aller("https://www.youtube.com/watch?v=court", 1.0)
    verifier(noir(n.page) and tout_arrete(n.page), "/watch d'une vidéo verticale courte : couvert")
    n.page.evaluate("history.pushState({}, '', '/watch?v=large'); source('large')")
    n.pause(1.0)
    verifier(libre(n.page), "puis vidéo horizontale dans le même lecteur : libéré")
    n.aller("https://www.youtube.com/watch?v=long", 1.0)
    verifier(libre(n.page) and joue(n.page), "vidéo verticale de plus de 3 minutes : libre")

    n.aller("https://www.youtube.com/watch?v=long&direct=1", 1.0)
    verifier(noir(n.page) and tout_arrete(n.page), "/watch d'un direct vertical : couvert")
    n.aller("https://www.youtube.com/watch?v=large&direct=1", 1.0)
    verifier(libre(n.page) and joue(n.page), "direct horizontal : libre")

    titre("Snapchat : onglet Spotlight d'un profil (#spotlight)")
    n.aller("https://www.snapchat.com/@nasa", 0.8)
    verifier(libre(n.page) and joue(n.page), "profil : libre")
    n.page.click("#onglet-spotlight")
    n.pause(0.5)
    verifier(noir(n.page) and tout_arrete(n.page) and n.attendre(n.son_coupe, 3), "onglet Spotlight : couvert et muet")
    n.page.go_back()
    n.pause(0.6)
    verifier(libre(n.page) and not n.son_coupe(), "retour au profil : libre")

    titre("Vidéos intégrées dans un autre site")
    n.aller("https://exemple.org/tiers", 1.5)
    cadres = {f.name: f for f in n.page.frames if f.name}
    for nom in ("tiktok", "ytcourt", "reel"):
        verifier(noir(cadres[nom]) and tout_arrete(cadres[nom]), "cadre intégré couvert : " + nom)
    verifier(libre(cadres["ytlong"]), "cadre intégré d'une vidéo horizontale : libre")
    verifier(not n.son_coupe(), "le site hôte n'est pas rendu muet")


def fils(n, captures):
    titre("Entrées Shorts / Reels masquées, le reste intact")
    n.aller("https://www.youtube.com/", 0.6)
    affichage = n.page.evaluate("""() => Object.fromEntries([...document.querySelectorAll('[id]')]
                                    .map(e => [e.id, getComputedStyle(e).display]))""")
    for ident in ("nav-shorts", "etagere", "reel", "grille", "item-short", "resultat-short", "onglet", "lien-short"):
        verifier(affichage.get(ident) == "none", "YouTube : masqué " + ident, affichage.get(ident))
    for ident in ("titre", "nav-accueil", "section-normale", "item-long"):
        verifier(affichage.get(ident) != "none", "YouTube : conservé " + ident, affichage.get(ident))
    ombre_de = lambda i: n.page.evaluate("i => getComputedStyle(document.getElementById(i)).display", i)
    for ident in ("puce-shorts", "filtre-shorts"):
        verifier(ombre_de(ident) == "none", "recherche : masqué " + ident, ombre_de(ident))
    for ident in ("puce-tout", "filtre-videos", "lien-description", "lien-commentaire", "publication"):
        verifier(ombre_de(ident) != "none", "YouTube : conservé " + ident, ombre_de(ident))
    # YouTube réutilise ses puces : le texte change, l'élément reste.
    n.page.evaluate("""() => { document.querySelector('#puce-shorts .ytChipShapeText').textContent = 'En direct';
                               document.querySelector('#puce-tout .ytChipShapeText').textContent = 'Shorts'; }""")
    n.pause(0.7)
    verifier(ombre_de("puce-shorts") != "none" and ombre_de("puce-tout") == "none", "puces réutilisées : suivies")

    titre("Reels dans les fils Instagram et Facebook")
    n.aller("https://www.instagram.com/fil", 1.6)
    visibilite = lambda s: n.page.evaluate("s => getComputedStyle(document.querySelector(s)).visibility", s)
    en_pause = lambda s: n.page.evaluate("s => document.querySelector(s).paused", s)
    cache = lambda s: n.page.evaluate("s => !!document.querySelector(s + ' > bfv-cache')", s)
    verifier(cache("#c-vert") and visibilite("#vert") == "hidden" and en_pause("#vert"), "Instagram : Reel vertical couvert")
    n.page.evaluate("document.querySelector('#vert').play().catch(() => {})")
    n.pause(0.3)
    verifier(en_pause("#vert"), "Reel couvert relancé : recoupé")
    verifier(not cache("#c-horiz") and visibilite("#horiz") == "visible" and not en_pause("#horiz"),
             "Instagram : vidéo horizontale intacte")
    verifier(not cache("#c-camera") and not en_pause("#camera"), "caméra / appel (flux direct) jamais touché")
    lu = ombre(n.page, "bfv-cache", LIRE_ECRAN)
    verifier(lu and lu["lignes"] == MESSAGE, "même texte sur le cache d'un Reel", lu)
    if captures:
        n.page.screenshot(path=os.path.join(captures, "fil_instagram.png"))
    verifier(n.page.evaluate("getComputedStyle(document.querySelector('#nav-reels')).display") == "none"
             and n.page.evaluate("getComputedStyle(document.querySelector('#nav-profil')).display") != "none",
             "Instagram : entrée Reels masquée, profil conservé")
    for chemin in ("/stories/quelquun/1/", "/direct/t/1/"):
        n.aller("https://www.instagram.com" + chemin, 1.0)
        verifier(n.page.evaluate("!document.querySelector('bfv-cache') && !document.querySelector('#vert').paused"),
                 "Instagram %s : non touché" % chemin)
    n.aller("https://www.facebook.com/", 1.6)
    verifier(cache("#lien-reel > div") and en_pause("#reel"), "Facebook : vidéo d'un Reel couverte")
    verifier(not cache("#a-texte > div") and not en_pause("#texte") and visibilite("#texte") == "visible",
             "Facebook : lien Reel dans le texte, vidéo horizontale intacte")
    verifier(cache("#a-vert > div") and en_pause("#vert"), "Facebook : vidéo verticale couverte")
    verifier(not cache("#a-horiz > div") and not en_pause("#horiz"), "Facebook : vidéo horizontale intacte")


def liens_reels(n, captures):
    titre("Reel dont la vidéo est à l'intérieur du lien : le cache reste visible")
    for url in ("https://www.instagram.com/liens", "https://www.facebook.com/"):
        n.aller(url, 1.6)
        ids = ["dans-lien", "direct"] if "instagram" in url else ["reel"]
        for ident in ids:
            lu = n.page.evaluate("""i => { const v = document.getElementById(i), c = v.parentElement.querySelector(':scope > bfv-cache');
                if (!c) return null;
                const r = v.getBoundingClientRect(), rc = c.getBoundingClientRect();
                const e = document.elementFromPoint(rc.left + rc.width / 2, rc.top + rc.height / 2);
                return {video: [r.width, r.height], cache: [rc.width, rc.height], dessus: e && e.tagName, pause: v.paused}; }""", ident)
            couvre = lu and lu["dessus"] == "BFV-CACHE" and lu["pause"] and lu["video"][1] > 100 and all(
                lu["cache"][k] >= lu["video"][k] - 1 for k in (0, 1))
            verifier(couvre, "cache affiché sur toute la vidéo : %s %s" % (urlparse(url).hostname, ident), lu)
        if "instagram" in url:
            if captures:
                n.page.screenshot(path=os.path.join(captures, "liens_reels.png"))
            affiche = lambda i: n.page.evaluate("i => getComputedStyle(document.getElementById(i)).display", i)
            verifier(affiche("vignette") == "none", "Instagram : vignette de Reel (sans vidéo) toujours masquée")


def compteur(n):
    titre("Compteur : une apparition compte une fois")
    n.sw.evaluate("() => chrome.storage.local.remove('blocages')")
    n.aller("https://exemple.org/", 3)

    def attendu(valeur, nom):
        n.pause(0.5)
        verifier(n.total() == valeur, nom + " (total %d)" % valeur, n.total())

    n.aller("https://www.youtube.com/shorts/a?v=court", 1.2)
    attendu(1, "ouverture d'un Short")
    for suite in "bcd":
        n.page.evaluate("s => history.pushState({}, '', '/shorts/' + s)", suite)
        n.pause(0.4)
    attendu(1, "défilement de Short en Short sous l'écran noir")
    n.pause(2.5)
    attendu(1, "écran resté affiché")
    n.page.reload()
    attendu(1, "rechargement immédiat de la page bloquée")
    n.page.evaluate("history.pushState({}, '', '/')")
    n.pause(1.5)
    n.page.evaluate("history.pushState({}, '', '/shorts/z')")
    attendu(2, "nouvelle apparition après être sorti")
    n.aller("https://exemple.org/", 3)
    n.page.go_back()
    n.pause(0.8)
    attendu(3, "retour sur la page bloquée")
    n.aller("https://exemple.org/", 3)
    n.aller("https://www.tiktok.com/", 0.3)
    n.page.evaluate("location.replace('https://www.tiktok.com/foryou')")
    n.pause(1.5)
    attendu(4, "redirection sous l'écran noir")
    n.aller("https://exemple.org/", 3)
    n.aller("https://exemple.org/tiers", 1.5)
    attendu(4, "vidéos intégrées et fils : non comptés")
    n.aller("https://www.instagram.com/fil", 1.2)
    attendu(4, "caches de fil non comptés")
    jours = n.stockage()["blocages"]
    verifier(list(jours) == [jour_simule()], "rangé au jour de Paris", jours)


def installation(n):
    titre("Onglets déjà ouverts à l'installation")
    n.aller("https://www.youtube.com/", 0.5)
    trouves = n.sw.evaluate("""async () => (await chrome.tabs.query(
        {url: chrome.runtime.getManifest().content_scripts[0].matches})).length""")
    verifier(trouves == 1, "l'extension sait retrouver les onglets des sites déjà ouverts", trouves)
    permissions = n.sw.evaluate("() => chrome.permissions.getAll()")
    verifier(sorted(permissions["permissions"]) == ["alarms", "storage"], "permissions : alarms et storage seulement",
             permissions)


def fenetre(n, captures, attendu_fini=False, nom="actif"):
    f = n.ctx.new_page()
    f.on("pageerror", lambda e: n.erreurs.append("fenêtre: %s" % e))
    f.on("console", lambda m: m.type == "error" and n.erreurs.append("fenêtre: " + m.text))
    f.set_viewport_size({"width": 340, "height": 600})
    f.goto("chrome-extension://%s/fenetre.html" % n.id)
    f.wait_for_timeout(500)
    lu = f.evaluate("""() => ({
        etat: document.getElementById('etat').textContent, jours: document.getElementById('jours').textContent,
        fin: document.getElementById('fin').textContent, pc: document.getElementById('pourcent').textContent,
        auj: document.getElementById('aujourdhui').textContent, total: document.getElementById('total').textContent,
        retrait: !document.getElementById('retrait').hidden,
        bandeau: !document.getElementById('bandeau').hidden,
        delai: document.getElementById('delai').textContent, bascule: document.getElementById('bascule').textContent, points: document.querySelectorAll('.point').length,
        sommets: document.querySelector('.courbe').getAttribute('points').split(' ').length,
        hauteur: document.documentElement.scrollHeight, texte: document.body.innerText,
        champs: [...document.querySelectorAll('input, button, select')].filter(e => e.offsetParent !== null)
                 .map(e => e.value || e.id) })""")
    if captures:
        f.screenshot(path=os.path.join(captures, "fenetre_%s.png" % nom), full_page=True)
    return f, lu


def bulle(f):
    return f.evaluate("""() => { const b = document.querySelector('.bulle');
        return b.getAttribute('visibility') === 'visible' ? b.textContent : ''; }""")


def dans_la_fenetre(f):
    """La bulle du graphique reste entièrement visible."""
    return f.evaluate("""() => { const r = document.querySelector('.bulle rect').getBoundingClientRect();
        return r.left >= 0 && r.right <= innerWidth && r.top >= 0 && r.bottom <= innerHeight; }""")


def themes(f, captures, nom):
    for theme, fond, courbe in (("Clair", "rgb(242, 242, 244)", "rgb(31, 79, 216)"),
                                ("Sombre", "rgb(0, 0, 0)", "rgb(125, 153, 232)")):
        f.click("label >> text=" + theme)
        lu = (f.evaluate("getComputedStyle(document.body).backgroundColor"),
              f.evaluate("getComputedStyle(document.querySelector('.courbe')).stroke"))
        verifier(lu == (fond, courbe), "graphique %s, thème %s : couleurs F1" % (nom, theme.lower()), lu)
        if captures:
            f.screenshot(path=os.path.join(captures, "graphique_%s_%s.png" % (nom, theme.lower())), full_page=True)
    f.click("label >> text=Auto")


def petite_fenetre(n, p, captures):
    titre("Petite fenêtre : aucun blocage")
    n.sw.evaluate("() => chrome.storage.local.set({installe: Date.now(), blocages: {}})")
    f, lu = fenetre(n, captures, nom="vide")
    verifier(lu["total"] == "0" and lu["auj"] == "0" and lu["sommets"] == 1 and lu["points"] == 1, "zéro blocage", lu)
    verifier("NaN" not in f.inner_html("#courbe") and "Infinity" not in f.inner_html("#courbe"), "courbe bien formée")
    f.click(".zone")
    verifier(bulle(f).endswith(": 0 blocage") and dans_la_fenetre(f), "valeur au clic : 0 blocage", bulle(f))
    themes(f, captures, "0")
    f.close()

    titre("Petite fenêtre : quelques jours")
    jours = [jour_simule(i) for i in (3, 2, 0)]
    n.sw.evaluate("d => chrome.storage.local.set(d)", {
        "installe": (maintenant() - 3 * 86400) * 1000, "blocages": dict(zip(jours, (2, 3, 1)))})
    f, lu = fenetre(n, captures, nom="clair")
    restants = (FIN.date() - PRINCIPAL.date()).days
    verifier(lu["etat"] == "Actif" and lu["jours"] == str(restants), "jours restants : %d" % restants, lu)
    verifier("1er juin 2027" in lu["fin"], "date de fin affichée")
    verifier(lu["auj"] == "1" and lu["total"] == "6", "compteur aujourd'hui / total", (lu["auj"], lu["total"]))
    verifier(lu["points"] == 4 and lu["sommets"] == 4, "un point rond par jour depuis le départ", lu["points"])
    hauteurs = f.evaluate("[...document.querySelectorAll('.point')].map(c => +c.getAttribute('cy'))")
    verifier(hauteurs[0] > hauteurs[1] == hauteurs[2] > hauteurs[3], "courbe cumulée (jamais redescendante)", hauteurs)
    verifier(lu["champs"] == ["auto", "clair", "sombre"] and not lu["retrait"],
             "seuls réglages : le thème (aucune désactivation, aucun choix de site)", lu["champs"])
    verifier(not any(mot in lu["texte"] for mot in ("YouTube", "TikTok", "Snapchat", "Instagram")),
             "pas de liste des sites")
    verifier(lu["hauteur"] <= 600, "tient dans la fenêtre du navigateur (600 px)", lu["hauteur"])
    part = f.evaluate("parseFloat(document.querySelector('#progres i').style.width)")
    voulu = 100 * (maintenant() - DEBUT.timestamp()) / (FIN.timestamp() - DEBUT.timestamp())
    verifier(abs(part - voulu) < 0.1, "barre de progression depuis le 1er janvier (%.2f %%)" % voulu, part)
    verifier(not lu["bandeau"], "après le 1er janvier : ni bandeau ni bouton d'arrêt")
    for rang, total in ((0, "2 blocages"), (2, "5 blocages"), (3, "6 blocages")):
        boite = f.locator(".point").nth(rang).bounding_box()
        f.mouse.move(boite["x"] + boite["width"] / 2, boite["y"] + boite["height"] / 2)
        verifier(bulle(f).endswith(": " + total) and dans_la_fenetre(f), "survol du jour %d : %s" % (rang + 1, total),
                 bulle(f))
    if captures:
        f.screenshot(path=os.path.join(captures, "fenetre_bulle.png"), full_page=True)
    f.mouse.move(5, 5)
    verifier(bulle(f) == "", "souris partie : bulle retirée", bulle(f))
    f.focus(".zone")
    f.keyboard.press("ArrowLeft")
    verifier(bulle(f).endswith(": 5 blocages"), "flèche gauche au clavier : jour précédent", bulle(f))
    themes(f, captures, "jours")
    fond = lambda: f.evaluate("getComputedStyle(document.body).backgroundColor")
    f.emulate_media(color_scheme="light")
    verifier(fond() == "rgb(242, 242, 244)", "Auto suit le système (clair)", fond())
    f.emulate_media(color_scheme="dark")
    verifier(fond() == "rgb(0, 0, 0)", "Auto suit le système (sombre)", fond())
    f.click("label >> text=Sombre")
    f.close()
    f, lu = fenetre(n, captures, nom="sombre")
    verifier(f.evaluate("document.documentElement.dataset.theme") == "sombre"
             and f.evaluate("document.querySelector('input:checked').value") == "sombre", "thème mémorisé")
    f.click("label >> text=Clair")
    f.emulate_media(color_scheme="dark")
    verifier(f.evaluate("getComputedStyle(document.body).backgroundColor") == "rgb(242, 242, 244)",
             "Clair forcé même si le système est sombre")
    f.click("label >> text=Auto")
    f.close()


def dates(p, serveur, temp, captures):
    def lancer(instant, profil, serveur_date=None):
        serveur.date = serveur_date
        serveur.sans_date = serveur.hors_ligne = False
        serveur.verifications.clear()
        dossier = os.path.join(temp, "profil-" + profil)
        return Navigateur(p, serveur, dossier, copie_horloge(temp, profil, instant))

    url = "https://www.youtube.com/shorts/abc?v=court"

    titre("Dates : la veille au soir (horloge du PC au 31 mai 2027 23:59)")
    n = lancer(FIN - dt.timedelta(minutes=1), "veille")
    n.aller(url, 0.8)
    verifier(noir(n.page) and not serveur.verifications, "encore bloqué, sans requête")
    f, lu = fenetre(n, captures, nom="veille")
    verifier(lu["jours"] == "1" and lu["etat"] == "Actif", "fenêtre : 1 jour restant", lu)
    f.close()
    n.fermer()

    titre("Dates : passage de minuit, page ouverte")
    n = lancer(FIN - dt.timedelta(seconds=6), "minuit", FIN + dt.timedelta(seconds=5))
    n.aller(url, 0.6)
    verifier(noir(n.page), "juste avant : couvert")
    verifier(n.attendre(lambda: libre(n.page), 12), "à la date de fin : libéré sans recharger")
    verifier(n.stockage().get("finVerifiee", 0) >= FIN.timestamp() * 1000, "fin mémorisée")
    n.page.evaluate("lecture()")
    n.pause(0.4)
    verifier(joue(n.page) and not n.son_coupe(), "lecture et son rétablis")
    n.fermer()

    titre("Dates : après le 1er juin")
    n = lancer(FIN + dt.timedelta(days=2), "apres", FIN + dt.timedelta(days=2))
    n.aller(url, 1.5)
    verifier(libre(n.page), "Short libre")
    for autre in ("https://www.tiktok.com/", "https://www.instagram.com/reels/", "https://www.facebook.com/",
                  "https://www.youtube.com/"):
        n.aller(autre, 1.2)
        verifier(libre(n.page) and not n.page.evaluate("!!document.querySelector('bfv-cache')")
                 and not n.son_coupe(), "plus rien sur " + autre)
    verifier(n.page.evaluate("getComputedStyle(document.querySelector('#etagere')).display") != "none",
             "étagères Shorts de retour")
    serveur.verifications.clear()
    n.aller(url, 1.0)
    verifier(libre(n.page) and not serveur.verifications, "ensuite : plus aucune vérification réseau")
    n.pause(5.5)
    verifier(n.total() == 0, "rien n'est compté après la fin", n.total())
    f, lu = fenetre(n, captures, nom="fini")
    verifier(lu["etat"] == "Terminé" and lu["jours"] == "0" and lu["retrait"] and lu["pc"] == "100 %",
             "fenêtre : terminé, comment retirer", lu)
    verifier(lu["hauteur"] <= 600, "fenêtre terminée : tient en hauteur", lu["hauteur"])
    f.evaluate("chrome.management.uninstallSelf = o => { window.appel = o; return Promise.resolve(); }")
    f.click("#retirer")
    verifier(f.evaluate("window.appel && window.appel.showConfirmDialog") is True, "bouton Désinstaller branché")
    f.close()
    n.fermer()

    titre("Horloge remise en arrière après la fin")
    # même extension, horloge remise à aujourd'hui ; le serveur, lui, est bien après le 1er juin
    n = lancer(dt.datetime.now(dt.timezone.utc), "apres", FIN + dt.timedelta(days=3))
    n.aller(url, 1.0)
    verifier(libre(n.page), "reste libre (la fin a été vérifiée)")
    n.fermer()

    titre("Horloge du PC avancée pour tricher (serveur encore en décembre)")
    n = lancer(FIN + dt.timedelta(days=30), "triche", dt.datetime.now(dt.timezone.utc))
    n.aller(url, 1.5)
    verifier(noir(n.page) and len(serveur.verifications) >= 1, "toujours bloqué", serveur.verifications)
    verifier("finVerifiee" not in n.stockage(), "fin non mémorisée")
    n.aller("https://www.tiktok.com/", 1.0)
    verifier(noir(n.page), "TikTok toujours bloqué")
    n.aller("https://www.youtube.com/", 0.8)
    verifier(n.page.evaluate("getComputedStyle(document.querySelector('#etagere')).display") == "none",
             "étagères toujours masquées")
    f, lu = fenetre(n, captures, nom="triche")
    verifier(lu["etat"] == "Actif" and not lu["retrait"], "fenêtre : pas de désinstallation proposée", lu)
    f.close()
    verifier(n.attendre(lambda: n.total() >= 1, 8), "horloge avancée : les blocages restent comptés", n.total())
    serveur.sans_date = True
    n.aller(url, 1.2)
    verifier(noir(n.page), "serveur sans date : bloqué")
    serveur.sans_date, serveur.hors_ligne = False, True
    n.aller(url, 1.2)
    verifier(noir(n.page), "vérification impossible : bloqué")
    serveur.hors_ligne, serveur.date = False, FIN + dt.timedelta(days=30)
    verifier(n.attendre(lambda: libre(n.page), 14), "nouvel essai automatique quand le serveur confirme")
    n.fermer()

    titre("Fenêtre et graphique après plusieurs mois (données factices)")
    instant = dt.datetime(2027, 4, 20, 18, 0, tzinfo=PARIS_ETE)
    n = lancer(instant, "mois")
    depart = dt.date(2026, 12, 29)
    blocages = {str(depart + dt.timedelta(days=i)): (i * 7) % 13 for i in range((instant.date() - depart).days + 1)}
    n.sw.evaluate("d => chrome.storage.local.set(d)", {
        "installe": dt.datetime(2026, 12, 29, 20, tzinfo=dt.timezone.utc).timestamp() * 1000, "blocages": blocages})
    f, lu = fenetre(n, captures, nom="mois")
    verifier(lu["sommets"] == len(blocages) and lu["total"] == str(sum(blocages.values())),
             "%d jours tracés, total cumulé" % len(blocages), (lu["sommets"], lu["total"]))
    verifier(lu["points"] == 0, "plus d'un mois : points ronds masqués", lu["points"])
    verifier(lu["hauteur"] <= 600, "tient toujours en hauteur", lu["hauteur"])
    boite = f.locator(".zone").bounding_box()
    f.mouse.click(boite["x"] + boite["width"] - 3, boite["y"] + boite["height"] / 2)
    verifier(bulle(f).startswith("20 avril : %d blocages" % sum(blocages.values())) and dans_la_fenetre(f),
             "clic au bout : total du dernier jour", bulle(f))
    f.mouse.click(boite["x"] + 2, boite["y"] + boite["height"] / 2)
    verifier(bulle(f) == "29 décembre : 0 blocage" and dans_la_fenetre(f), "clic au début : premier jour", bulle(f))
    f.mouse.click(boite["x"] + boite["width"] / 2, boite["y"] + boite["height"] / 2)
    verifier(dans_la_fenetre(f) and f.evaluate("document.querySelector('.marque').getAttribute('visibility')")
             == "visible", "clic au milieu : point mis en évidence", bulle(f))
    themes(f, captures, "mois")
    f.close()
    n.fermer()


def etat_fenetre(n, captures, nom):
    f, lu = fenetre(n, captures, nom=nom)
    f.close()
    return lu


def avant_le_verrou(p, serveur, temp, captures):
    def lancer(instant, profil, serveur_date=None):
        serveur.date = serveur_date or instant
        serveur.sans_date = serveur.hors_ligne = False
        serveur.verifications.clear()
        return Navigateur(p, serveur, os.path.join(temp, "profil-" + profil), copie_horloge(temp, profil, instant))

    url = "https://www.youtube.com/shorts/abc?v=court"
    veille = DEBUT - dt.timedelta(days=2, hours=1, minutes=30)

    titre("Avant le 1er janvier : activée par défaut, pour essayer")
    n = lancer(veille, "libre")
    n.aller(url, 0.8)
    verifier(noir(n.page) and n.attendre(n.son_coupe, 3), "bloque déjà (essai)")
    verifier(not serveur.verifications, "activée : aucune requête ajoutée")
    lu = etat_fenetre(n, captures, "avant_active")
    verifier(lu["bandeau"] and lu["delai"] == "Verrou dans 2 j 1 h" and lu["bascule"] == "Désactiver"
             and lu["etat"] == "Actif", "bandeau : Verrou dans 2 j 1 h, bouton Désactiver", lu)
    verifier("Désinstaller" in lu["texte"], "propose le retrait de l'extension")
    verifier(lu["pc"] == "0 %", "progression à 0 % avant le 1er janvier", lu["pc"])
    verifier(lu["champs"] == ["bascule", "retirer-avant", "auto", "clair", "sombre"],
             "boutons Désactiver et Désinstaller", lu["champs"])
    verifier(lu["hauteur"] <= 600, "fenêtre avec bandeau : tient en hauteur", lu["hauteur"])
    f, _ = fenetre(n, None, nom="x")
    f.evaluate("chrome.management.uninstallSelf = o => { window.appel = o; return Promise.resolve(); }")
    f.click("#retirer-avant")
    f.wait_for_timeout(200)
    verifier(f.evaluate("window.appel && window.appel.showConfirmDialog") is True, "Désinstaller branché")
    f.close()

    titre("Avant le 1er janvier : désactiver puis réactiver")
    f, _ = fenetre(n, None, nom="x")
    f.click("#bascule")
    f.wait_for_timeout(600)
    verifier(f.inner_text("#etat") == "Désactivé" and f.inner_text("#bascule") == "Activer", "fenêtre : désactivé")
    if captures:
        f.screenshot(path=os.path.join(captures, "fenetre_avant_arretee.png"), full_page=True)
    verifier(f.evaluate("document.documentElement.scrollHeight") <= 600, "toujours en 600 px")
    n.page.bring_to_front()
    n.pause(0.6)
    verifier(libre(n.page) and not n.son_coupe(), "page déjà ouverte : écran retiré, son rendu")
    n.page.evaluate("lecture()")
    n.pause(0.4)
    verifier(joue(n.page), "lecture possible")
    total = n.total()
    for autre in (url, "https://www.tiktok.com/", "https://www.instagram.com/reels/", "https://www.facebook.com/",
                  "https://www.youtube.com/"):
        n.aller(autre, 0.9)
        verifier(libre(n.page) and not n.page.evaluate("!!document.querySelector('bfv-cache')")
                 and not n.son_coupe(), "désactivé, libre : " + autre)
    verifier(n.page.evaluate("getComputedStyle(document.querySelector('#etagere')).display") != "none",
             "désactivé : étagères Shorts visibles")
    verifier(n.total() == total, "désactivé : rien de compté", (total, n.total()))
    verifier(serveur.verifications and "finVerifiee" not in n.stockage() and not n.stockage().get("verrou"),
             "désactivé : heure du serveur consultée, pas encore de verrou", len(serveur.verifications))
    n.aller(url, 0.8)
    f.bring_to_front()
    f.click("#bascule")
    f.wait_for_timeout(600)
    n.page.bring_to_front()
    n.pause(0.6)
    verifier(noir(n.page) and tout_arrete(n.page), "réactivé : page ouverte couverte aussitôt")
    f.bring_to_front()
    f.click("#bascule")
    f.wait_for_timeout(400)
    f.close()

    titre("Horloge reculée pour rester libre (le serveur est en janvier)")
    serveur.date = DEBUT + dt.timedelta(days=3)
    n.page.bring_to_front()
    n.aller(url, 1.2)
    verifier(noir(n.page), "désactivé mais date réelle passée : bloqué")
    verifier(n.stockage().get("verrou") is True, "verrou mémorisé")
    lu = etat_fenetre(n, captures, "recule")
    verifier(not lu["bandeau"] and lu["etat"] == "Actif" and lu["champs"] == ["auto", "clair", "sombre"],
             "fenêtre : plus de bandeau ni de bouton", lu)
    n.fermer()

    titre("Passage du 1er janvier à 00:00, page ouverte et blocage arrêté")
    n = lancer(DEBUT - dt.timedelta(seconds=8), "minuit1er")
    n.sw.evaluate("() => chrome.storage.local.set({actif: false})")
    n.aller(url, 0.8)
    verifier(libre(n.page), "juste avant minuit : libre")
    f, lu = fenetre(n, None, nom="x")
    verifier(lu["bandeau"] and lu["delai"] == "Verrou dans 1 min", "bandeau dans la dernière minute", lu["delai"])
    verifier(n.attendre(lambda: f.evaluate("document.getElementById('bandeau').hidden"), 12),
             "fenêtre ouverte : le bandeau disparaît à minuit")
    verifier(f.inner_text("#etat") == "Actif", "état : Actif")
    f.close()
    n.page.bring_to_front()
    verifier(n.attendre(lambda: noir(n.page), 4), "la page ouverte est couverte sans recharger")
    verifier(n.stockage().get("verrou") is True and n.attendre(n.son_coupe, 3), "verrou mémorisé, son coupé")
    n.fermer()

    titre("Après le 1er janvier : rien ne désactive, même horloge reculée")
    # même extension et même mémoire, horloge reculée en décembre ; le serveur est en janvier
    n = lancer(veille, "minuit1er", DEBUT + dt.timedelta(days=3))
    verifier(n.stockage().get("verrou") is True, "mémoire conservée")
    n.aller(url, 0.8)
    verifier(noir(n.page), "toujours bloqué")
    n.sw.evaluate("() => chrome.storage.local.set({actif: false})")
    n.pause(0.8)
    verifier(noir(n.page), "réglage « arrêté » forcé en mémoire : sans effet")
    n.aller("https://www.tiktok.com/", 0.8)
    verifier(noir(n.page), "TikTok bloqué")
    lu = etat_fenetre(n, captures, "verrouille")
    verifier(not lu["bandeau"] and not lu["retrait"] and lu["champs"] == ["auto", "clair", "sombre"],
             "fenêtre : aucun moyen de désactiver", lu)
    n.fermer()


def relecture(p, serveur, temp, captures):
    serveur.date = None
    serveur.sans_date = serveur.hors_ligne = False

    def lancer(instant, profil, serveur_date=None, **options):
        serveur.date = serveur_date or instant
        serveur.verifications.clear()
        return Navigateur(p, serveur, os.path.join(temp, "profil-" + profil), copie_horloge(temp, profil, instant),
                          **options)

    url = "https://www.youtube.com/shorts/abc?v=court"
    en_pause = lambda n, s: n.page.evaluate("s => document.querySelector(s).paused", s)
    cache = lambda n, s: n.page.evaluate("s => !!document.querySelector(s + ' > bfv-cache')", s)

    titre("Faux positifs à éviter")
    n = lancer(PRINCIPAL, "faux")
    n.aller("https://www.youtube.com/watch?v=large&cache=1", 1.5)
    verifier(libre(n.page), "lecteur Shorts caché resté dans la page : vidéo longue non couverte")
    n.aller("https://www.instagram.com/tot", 1.5)
    verifier(n.page.evaluate("window.lance") == "oui" and not en_pause(n, "#tot") and not cache(n, "#ici"),
             "Instagram : vidéo horizontale lancée tôt, jamais coupée", n.page.evaluate("window.lance"))
    n.aller("https://www.facebook.com/", 1.6)
    verifier(not cache(n, "#a-comm > div") and not en_pause(n, "#comm"),
             "Facebook : lien Reel dans un commentaire sans effet")
    n.page.evaluate("() => { const v = document.querySelector('#vert'); v.src = '/large.webm'; v.play(); }")
    n.pause(1.2)
    verifier(not cache(n, "#a-vert > div") and n.page.evaluate("""() => { const v = document.querySelector('#vert');
                 return v.parentElement.style.position === '' && getComputedStyle(v).visibility === 'visible'
                        && !v.muted; }"""), "vidéo devenue horizontale : découverte, page remise en état")
    n.aller("https://www.instagram.com/direct/r/", 0.8)
    verifier(n.page.evaluate("getComputedStyle(document.querySelector('#recu')).display") != "none",
             "Instagram : Reel reçu en message non masqué")

    titre("Son, compteur et onglets multiples")
    n.aller("https://www.youtube.com/", 0.8)
    n.page.evaluate("() => { history.pushState({}, '', '/shorts/a'); history.replaceState({}, '', '/'); }")
    n.pause(1.0)
    verifier(libre(n.page) and not n.son_coupe(), "aller-retour instantané : l'onglet ne reste pas muet")
    n.sw.evaluate("() => chrome.storage.local.remove('blocages')")
    onglets = [n.ctx.new_page() for _ in range(10)]
    for o in onglets:
        o.evaluate("u => { location.href = u; }", url)
    n.pause(4)
    verifier(n.total() == 10, "dix onglets à la fois : 10 blocages", n.total())
    for o in onglets:
        o.close()

    titre("Écrire la mémoire à la main ne débloque rien")
    n.aller(url, 0.8)
    n.sw.evaluate("() => chrome.storage.local.set({finVerifiee: 1.9e12})")
    n.pause(0.8)
    serveur.hors_ligne = True
    n.sw.evaluate("() => chrome.storage.local.set({finVerifiee: 1.9e12})")
    n.aller("https://www.instagram.com/reels/", 1.0)
    verifier(noir(n.page), "fausse fin et serveur injoignable : reste couverte")
    serveur.hors_ligne = False
    n.aller(url, 0.8)
    n.sw.evaluate("() => chrome.storage.local.set({finVerifiee: 1.9e12, actif: false})")
    n.pause(1.0)
    verifier(noir(n.page), "page ouverte : toujours couverte")
    n.sw.evaluate("() => chrome.storage.local.set({finVerifiee: 1.9e12})")
    n.aller("https://www.tiktok.com/", 1.2)
    verifier(noir(n.page), "nouvelle page : couverte")
    verifier("finVerifiee" not in n.stockage(), "fausse fin effacée")
    n.sw.evaluate("() => chrome.storage.local.remove('verrou')")
    n.aller(url, 1.0)
    verifier(noir(n.page) and n.stockage().get("verrou") is True, "verrou effacé à la main : reposé")
    n.fermer()

    titre("Horloge réglée en 2027 par erreur avant le 1er janvier, puis corrigée")
    veille = DEBUT - dt.timedelta(days=2)
    n = lancer(DEBUT + dt.timedelta(days=5), "erreur", veille)
    n.aller(url, 1.0)
    verifier(noir(n.page) and n.stockage().get("verrou") is True, "horloge en avance : verrou posé")
    n.fermer()
    n = lancer(veille, "erreur")
    n.sw.evaluate("() => chrome.storage.local.set({actif: false})")
    n.aller(url, 1.5)
    verifier(libre(n.page) and not n.stockage().get("verrou"), "horloge corrigée : le serveur rouvre la période libre")
    lu = etat_fenetre(n, None, "x")
    verifier(lu["bandeau"], "bandeau de retour", lu)
    n.fermer()

    titre("Alerte si mal activé (planche « ! »)")
    n = lancer(PRINCIPAL, "alerte", prive=False)
    badge = lambda: n.sw.evaluate("() => chrome.action.getBadgeText({})")
    verifier(n.attendre(lambda: badge() == "!", 4), "pastille « ! » sur l'icône", badge())
    f, lu = fenetre(n, captures, nom="alerte")
    verifier(f.is_visible("#alerte") and f.is_visible("#manque-prive") and not f.is_visible("#manque-sites")
             and lu["etat"] == "Incomplet", "navigation privée non couverte : alerte", lu)
    verifier(f.is_visible("#courbe") and f.is_visible("#total"), "navigation privée seule : graphique conservé")
    verifier(lu["hauteur"] <= 600, "tient en hauteur", lu["hauteur"])
    f.click("label >> text=Sombre")
    f.wait_for_timeout(200)
    if captures:
        f.screenshot(path=os.path.join(captures, "fenetre_alerte_sombre.png"), full_page=True)
    f.close()
    n.regler_extension({"incognitoAccess": True})
    verifier(n.attendre(lambda: badge() == "", 4), "autorisé : pastille retirée", badge())
    f, lu = fenetre(n, captures, nom="alerte_levee")
    verifier(not f.is_visible("#alerte") and f.is_visible("#courbe") and lu["etat"] == "Actif", "alerte levée")
    f.close()
    n.regler_extension({"hostAccess": "ON_CLICK"})
    f, lu = fenetre(n, captures, nom="alerte_sites")
    verifier(f.is_visible("#manque-sites") and lu["etat"] == "Incomplet", "accès « au clic » : alerte", lu)
    verifier(not f.is_visible("#courbe") and f.is_visible("#total") and lu["hauteur"] <= 600,
             "accès aux sites coupé : total seul", lu["hauteur"])
    verifier(n.attendre(lambda: badge() == "!", 4), "accès « au clic » : pastille", badge())
    f.close()
    n.fermer()

    titre("Retour depuis le cache de retour du navigateur")
    n = lancer(PRINCIPAL, "cache", retour_cache=True)
    n.aller("https://www.tiktok.com/x", 1.2)
    n.page.evaluate("window.marque = 1")
    n.aller("https://exemple.org/", 3.5)
    avant = n.total()
    n.page.evaluate("setTimeout(() => history.back())")  # sinon la réponse se perd dans la navigation
    n.pause(1.5)
    garde = n.page.evaluate("window.marque") == 1
    verifier(garde and noir(n.page) and n.total() == avant + 1, "page restaurée : couverte et comptée une fois",
             (garde, avant, n.total()))

    titre("Rechargement de l'extension : les appels ne sont pas coupés")
    appel = n.ctx.new_page()
    appel.goto("https://www.facebook.com/groupcall/SALLE")
    video = n.ctx.new_page()
    video.goto("https://www.youtube.com/watch?v=large")
    n.pause(0.5)
    for o in (appel, video):
        o.evaluate("window.marque = 1")
    n.regler_extension(None, recharger=True)
    n.pause(2)
    verifier(video.evaluate("window.marque") != 1, "onglet YouTube rechargé")
    verifier(appel.evaluate("window.marque") == 1, "onglet d'appel intact")
    n.fermer()


def corrections(p, serveur, temp, captures):
    serveur.sans_date = serveur.hors_ligne = False

    def lancer(instant, profil, serveur_date=None, **options):
        serveur.date = serveur_date or instant
        serveur.verifications.clear()
        return Navigateur(p, serveur, os.path.join(temp, "profil-" + profil), copie_horloge(temp, profil, instant),
                          **options)

    url = "https://www.youtube.com/shorts/abc?v=court"
    veille = DEBUT - dt.timedelta(days=2)
    bas_theme = "document.querySelector('fieldset').getBoundingClientRect().bottom"

    titre("Table des adresses")
    n = lancer(veille, "table")
    f, _ = fenetre(n, None, nom="x")
    oui = ["youtube.com/shorts", "youtube.com/shorts/x", "youtube.com/@a/shorts", "youtube.com/channel/UC1/shorts",
           "youtube.com/user/a/shorts", "youtube.com/c/shorts/shorts", "youtube.com/nasa/shorts",
           "youtube.com/feed/subscriptions/shorts", "youtube.com/source/abc/shorts", "youtube.com/hashtag/x/shorts",
           "www.instagram.com/reels/", "www.instagram.com/reel/x/", "www.instagram.com/a/reel/x/",
           "www.instagram.com/share/reel/x", "www.facebook.com/reel/1", "www.facebook.com/watch/reels/",
           "fr-fr.facebook.com/reel/1", "www.facebook.com/page/reels/", "www.facebook.com/page/reels_tab",
           "www.facebook.com/groups/12/reels/", "www.facebook.com/people/Nom/100/reels_tab",
           "www.snapchat.com/spotlight", "www.snapchat.com/fr-FR/spotlight", "www.snapchat.com/@a/spotlight/W7",
           "www.snapchat.com/add/a#spotlight", "www.snapchat.com/add/a?tab=Spotlight", "ads.tiktok.com/"]
    non = ["youtube.com/@shorts", "youtube.com/c/shorts", "youtube.com/user/shorts", "youtube.com/hashtag/shorts",
           "youtube.com/creators/shorts", "youtube.com/creators/create/shorts/", "youtube.com/howyoutubeworks/shorts/",
           "youtube.com/intl/fr/creators/shorts/", "youtube.com/results?search_query=a/shorts",
           "www.instagram.com/explore/tags/reels/", "help.instagram.com/reels/", "business.instagram.com/instagram/reels",
           "creators.instagram.com/reels", "www.facebook.com/help/reels", "www.facebook.com/business/reels",
           "www.facebook.com/creators/reels/", "www.facebook.com/groups/reels/", "www.facebook.com/hashtag/reels",
           "www.facebook.com/reel.smith", "www.facebook.com/videos/1", "www.snapchat.com/add/spotlight",
           "www.snapchat.com/@spotlight", "www.snapchat.com/@nasa", "web.snapchat.com/"]
    faux = f.evaluate("([o, n]) => o.filter(u => !bfvAdresseBloquee('https://' + u)).concat("
                      "n.filter(u => bfvAdresseBloquee('https://' + u)))", [oui, non])
    verifier(not faux, "%d adresses à couvrir, %d à laisser" % (len(oui), len(non)), faux)

    titre("Police de la petite fenêtre : aucun caractère pris ailleurs")
    f.close()
    n.regler_extension({"hostAccess": "ON_CLICK", "incognitoAccess": False})  # recharge l'extension
    f, _ = fenetre(n, None, nom="x")  # avec les deux alertes : le plus de textes possible
    cdp = f.context.new_cdp_session(f)
    cdp.send("DOM.enable")
    cdp.send("CSS.enable")
    autres = set()

    def parcourir(noeud):
        if noeud["nodeType"] == 3 and noeud["nodeValue"].strip():
            try:
                utilisees = cdp.send("CSS.getPlatformFontsForNode", {"nodeId": noeud["nodeId"]})["fonts"]
            except Exception:
                utilisees = []
            autres.update((u["familyName"], noeud["nodeValue"].strip()[:30]) for u in utilisees if not u.get("isCustomFont"))
        for enfant in noeud.get("children", []):
            parcourir(enfant)

    parcourir(cdp.send("DOM.getDocument", {"depth": -1, "pierce": True})["root"])
    verifier(not autres, "tous les textes avec la police de la fenêtre", sorted(autres)[:5])
    f.close()
    n.fermer()

    titre("Avant le 1er janvier sans navigation privée : tout tient, thème visible")
    n = lancer(veille, "serre", prive=False)
    f, lu = fenetre(n, captures, nom="avant_alerte")
    verifier(lu["bandeau"] and f.is_visible("#alerte") and f.is_visible("#courbe"), "bandeau, alerte et graphique", lu)
    verifier(lu["hauteur"] <= 600 and f.evaluate(bas_theme) <= 600, "activé : 600 px au plus", lu["hauteur"])
    f.click("#bascule")
    f.wait_for_timeout(600)
    verifier(f.evaluate(bas_theme) <= 600, "désactivé : thème visible", f.evaluate(bas_theme))
    f.click("#bascule")
    f.wait_for_timeout(600)

    titre("Désinstaller puis « Annuler » ; refus de Chrome")
    refuser = """m => { chrome.management.uninstallSelf = () => Promise.reject(new Error(m)); }"""
    aide = lambda: f.is_visible("#aide-avant") and f.inner_text("#aide-avant")
    f.evaluate(refuser, "Extension abc uninstall canceled by user.")
    f.click("#retirer-avant")
    f.wait_for_timeout(1500)
    verifier(not aide() and f.inner_text("#delai").startswith("Verrou dans"), "« Annuler » : aucun message", aide())
    f.evaluate(refuser, "Extension abc cannot be modified by user.")
    f.click("#retirer-avant")
    f.wait_for_timeout(1800)
    verifier(aide() and "Impossible ici" in aide(), "refus de Chrome : message toujours là après 1,8 s", aide())
    verifier(f.evaluate(bas_theme) <= 600, "avec le message : thème visible", f.evaluate(bas_theme))
    if captures:
        f.screenshot(path=os.path.join(captures, "fenetre_avant_alerte_refus.png"), full_page=True)
    f.close()
    n.fermer()

    titre("Minuit passe sans aucun site ouvert ni fenêtre")
    n = lancer(DEBUT - dt.timedelta(seconds=8), "sans-trace")
    n.aller("https://exemple.org/", 0.3)
    alarmes = n.sw.evaluate("() => chrome.alarms.getAll()")
    verifier([a["name"] for a in alarmes] == ["verrou"], "alarme posée pour minuit", alarmes)
    verifier(not n.stockage().get("verrou"), "avant minuit : pas de verrou")
    verifier(n.attendre(lambda: n.stockage().get("verrou") is True, 45), "à minuit : verrou mémorisé sans rien ouvrir")
    n.fermer()
    n = lancer(veille, "sans-trace", DEBUT + dt.timedelta(days=1))
    f, lu = fenetre(n, None, nom="x")
    verifier(not lu["bandeau"] and lu["champs"] == ["auto", "clair", "sombre"] and not serveur.verifications,
             "horloge reculée ensuite : toujours verrouillé, sans même interroger un site", lu)
    f.close()
    n.fermer()

    titre("Navigateur fermé à minuit puis horloge reculée : la fenêtre demande l'heure")
    n = lancer(veille, "ferme", DEBUT + dt.timedelta(days=1))
    verifier(not n.stockage().get("verrou"), "aucune trace du 1er janvier")
    f, lu = fenetre(n, None, nom="x")
    verifier(n.attendre(lambda: n.stockage().get("verrou") is True, 4), "heure d'un site : verrou posé")
    f.wait_for_timeout(300)
    verifier(f.evaluate("document.getElementById('bandeau').hidden"), "plus de Désactiver ni de Désinstaller")
    f.close()
    n.fermer()

    titre("Sites injoignables à l'ouverture, puis joignables au clic")
    n = lancer(veille, "injoignable")
    serveur.hors_ligne = True
    f, lu = fenetre(n, None, nom="x")
    f.wait_for_timeout(500)
    verifier(lu["bandeau"] and len(serveur.verifications) >= 2, "hors ligne : horloge du PC crue, autres sites essayés",
             serveur.verifications)
    serveur.hors_ligne, serveur.date = False, DEBUT + dt.timedelta(days=1)
    f.click("#bascule")
    f.wait_for_timeout(600)
    memoire = n.stockage()
    verifier(memoire.get("actif") is not False and memoire.get("verrou") is True
             and f.evaluate("document.getElementById('bandeau').hidden"), "clic sur Désactiver : refusé, verrouillé", memoire)
    f.close()
    n.fermer()

    titre("Extension désactivée dans la page « Extensions » avant le 1er janvier")
    n = lancer(veille, "eteinte")
    n.aller(url, 1.0)
    verifier(noir(n.page), "couvert")
    ext = n.ctx.new_page()
    ext.goto("chrome://extensions/")
    ext.evaluate("id => new Promise(f => chrome.management.setEnabled(id, false, () => f()))", n.id)
    ext.wait_for_timeout(1500)
    ext.close()
    n.page.bring_to_front()
    n.page.wait_for_timeout(1000)
    verifier(libre(n.page) and not n.page.evaluate("!!document.querySelector('bfv-cache')"),
             "page déjà ouverte : écran noir retiré")
    n.page.evaluate("lecture()")
    n.pause(0.5)
    verifier(joue(n.page), "lecture possible")
    n.fermer()


def tout(p, serveur, temp, captures):
    n = Navigateur(p, serveur, os.path.join(temp, "profil"), copie_horloge(temp, "principal", PRINCIPAL))
    installation(n)
    adresses(n)
    ecran(n, captures)
    navigation(n)
    fils(n, captures)
    liens_reels(n, captures)
    compteur(n)
    petite_fenetre(n, p, captures)
    verifier(not n.erreurs, "aucune erreur JavaScript", n.erreurs[:5])
    n.fermer()
    dates(p, serveur, temp, captures)
    avant_le_verrou(p, serveur, temp, captures)
    relecture(p, serveur, temp, captures)


def main():
    analyse = argparse.ArgumentParser()
    analyse.add_argument("--captures")
    analyse.add_argument("--seulement", choices=["corrections"])
    args = analyse.parse_args()
    if args.captures:
        os.makedirs(args.captures, exist_ok=True)
    temp = tempfile.mkdtemp(prefix="bfv-essais-")
    try:
        fichiers = {"court.webm": video(temp, "court", 180, 320, 8), "large.webm": video(temp, "large", 320, 180, 8),
                    "long.webm": video(temp, "long", 90, 160, 200), "son.wav": son()}
        serveur = Serveur(fichiers)
        with sync_playwright() as p:
            if not args.seulement:
                tout(p, serveur, temp, args.captures)
            corrections(p, serveur, temp, args.captures)
    finally:
        shutil.rmtree(temp, ignore_errors=True)
    print("\n%d réussis, %d échecs (%.0f s)" % (len(reussis), len(echecs), time.monotonic() - PROCESSUS))
    for e in echecs:
        print("  ECHEC " + e)
    sys.exit(1 if echecs else 0)


if __name__ == "__main__":
    main()
