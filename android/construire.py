#!/usr/bin/env python3
"""Construit BloqueurVertical.apk sans Gradle ni dépendance : aapt2, javac, d8, zipalign, apksigner.

La compilation se fait sur une copie dans un dossier temporaire ; seul l'APK revient dans le projet.
La clé de signature et son mot de passe sont dans « prive/ » (créés une seule fois, à ne jamais publier).
"""
import glob
import os
import secrets
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

ICI = Path(__file__).resolve().parent
PRIVE = ICI / "prive"
CLE = PRIVE / "cle-signature.p12"
MOT_DE_PASSE = PRIVE / "mot-de-passe.txt"
APK = ICI / "BloqueurVertical.apk"
MIN_SDK, TARGET_SDK = 31, 35
VERSION_CODE, VERSION_NAME = 1, "1.0"
EXE = ".exe" if os.name == "nt" else ""
BAT = ".bat" if os.name == "nt" else ""


def outils_cle():
    """Dossier « outils » de la clé USB, s'il existe au-dessus du projet."""
    for parent in ICI.parents:
        if (parent / "outils").is_dir():
            return parent / "outils"
    return None


def trouver_sdk():
    cle = outils_cle()
    candidats = [os.environ.get("ANDROID_SDK_ROOT"), os.environ.get("ANDROID_HOME"),
                 cle and cle / "android-sdk", Path.home() / "Android" / "Sdk"]
    for c in candidats:
        if not c:
            continue
        c = Path(c)
        jars = sorted(c.glob(f"platforms/android-{TARGET_SDK}/android.jar"))
        outils = sorted(c.glob(f"build-tools/{TARGET_SDK}.*"))
        if jars and outils and (outils[-1] / f"aapt2{EXE}").exists():
            return outils[-1], jars[-1]
    sys.exit(f"SDK Android introuvable (il faut platforms/android-{TARGET_SDK} et build-tools/{TARGET_SDK}.x).")


def trouver_jdk():
    cle = outils_cle()
    candidats = [cle and cle / "jdk21", os.environ.get("JAVA_HOME")]
    for c in candidats:
        if c and (Path(c) / "bin" / f"javac{EXE}").exists():
            return Path(c) / "bin"
    javac = shutil.which("javac")
    if javac:
        return Path(javac).resolve().parent
    sys.exit("JDK introuvable.")


def lancer(*commande, env=None):
    subprocess.run([str(c) for c in commande], check=True, env=env)


def creer_cle(jdk, env):
    if CLE.exists() and MOT_DE_PASSE.exists():
        return
    if CLE.exists() or MOT_DE_PASSE.exists() or APK.exists():
        sys.exit("prive/ est absent ou incomplet : remettre la sauvegarde de la clé. Sans elle, l'appli déjà "
                 "installée ne pourrait plus être mise à jour. (Première construction : supprimer l'APK.)")
    PRIVE.mkdir(exist_ok=True)
    MOT_DE_PASSE.write_text(secrets.token_urlsafe(24) + "\n", encoding="ascii")
    lancer(jdk / f"keytool{EXE}", "-genkeypair", "-keystore", CLE, "-storetype", "PKCS12",
           "-storepass:file", MOT_DE_PASSE, "-alias", "bloqueur", "-keyalg", "RSA", "-keysize", "3072",
           "-validity", "10000", "-dname", "CN=Bloqueur vertical", env=env)
    print(f"Clé de signature créée dans {PRIVE}")


def main():
    jdk = trouver_jdk()
    bt, android_jar = trouver_sdk()
    env = dict(os.environ, JAVA_HOME=str(jdk.parent), PATH=str(jdk) + os.pathsep + os.environ.get("PATH", ""))
    creer_cle(jdk, env)

    with tempfile.TemporaryDirectory(prefix="bloqueur-") as tmp:
        t = Path(tmp)
        for nom in ("java", "res"):
            shutil.copytree(ICI / nom, t / nom)
        shutil.copy(ICI / "AndroidManifest.xml", t / "AndroidManifest.xml")
        (t / "gen").mkdir()
        (t / "classes").mkdir()
        (t / "dex").mkdir()

        lancer(bt / f"aapt2{EXE}", "compile", "--dir", t / "res", "-o", t / "res.zip")
        lancer(bt / f"aapt2{EXE}", "link", "-o", t / "base.apk", "-I", android_jar,
               "--manifest", t / "AndroidManifest.xml", "--java", t / "gen",
               "--min-sdk-version", MIN_SDK, "--target-sdk-version", TARGET_SDK,
               "--version-code", VERSION_CODE, "--version-name", VERSION_NAME, t / "res.zip")
        sources = glob.glob(str(t / "java" / "**" / "*.java"), recursive=True)
        sources += glob.glob(str(t / "gen" / "**" / "*.java"), recursive=True)
        lancer(jdk / f"javac{EXE}", "-encoding", "UTF-8", "--release", "11", "-Xlint:-options",
               "-classpath", android_jar, "-d", t / "classes", *sources)
        classes = glob.glob(str(t / "classes" / "**" / "*.class"), recursive=True)
        lancer(bt / f"d8{BAT}", "--release", "--min-api", MIN_SDK, "--lib", android_jar,
               "--output", t / "dex", *classes, env=env)
        with zipfile.ZipFile(t / "base.apk", "a", zipfile.ZIP_DEFLATED) as z:
            z.write(t / "dex" / "classes.dex", "classes.dex")
        lancer(bt / f"zipalign{EXE}", "-f", "-p", "4", t / "base.apk", t / "aligne.apk")
        signe = t / "signe.apk"
        lancer(bt / f"apksigner{BAT}", "sign", "--ks", CLE, "--ks-pass", f"file:{MOT_DE_PASSE}",
               "--ks-key-alias", "bloqueur", "--v4-signing-enabled", "false", "--out", signe,
               t / "aligne.apk", env=env)
        lancer(bt / f"apksigner{BAT}", "verify", "--min-sdk-version", MIN_SDK, signe, env=env)
        shutil.copyfile(signe, APK)
    print(f"{APK} ({APK.stat().st_size // 1024} Ko)")


if __name__ == "__main__":
    main()
