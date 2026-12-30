# Bloqueur Format Vertical

Écran noir sur les vidéos au format vertical (YouTube Shorts, Reels Instagram et Facebook, TikTok, Snapchat
Spotlight) ; les vidéos longues de YouTube restent libres. Projet réalisé avec l'IA Claude.

Période : avant le 1er janvier 2027, activation et désinstallation libres ; du 1er janvier au 1er juin 2027 (heure de
Paris), **aucun moyen de le désactiver ni de le désinstaller** ; ensuite, plus aucun blocage.

> À installer en connaissance de cause : ne l'installez pas sur un téléphone que vous ne voulez pas verrouiller.

## Android (`android/`)

Service d'accessibilité et administrateur de l'appareil, Android 12 ou plus. Construction, avec le SDK Android
(plateforme et build-tools 35) et un JDK :

    python3 android/construire.py

La première construction crée une clé de signature dans `android/prive/` (à sauvegarder, jamais publiée). Essayé sur
émulateur Android 16, pas sur un téléphone Samsung.

## PC (`extension/`)

Extension Chrome (Manifest V3) : `chrome://extensions`, mode développeur, « Charger l'extension non empaquetée ».

## Essais (`tests/`)

    python3 -B tests/android/tester.py
    python3 -B tests/extension/test_extension.py

Les seconds demandent Playwright pour Python et Pillow.

Police Roboto (Google, licence Apache 2.0).

## En ligne

https://bloqueur-format-vertical.pages.dev (mot de passe visiteur : `bloqueurformatvertical_visiteur`).
