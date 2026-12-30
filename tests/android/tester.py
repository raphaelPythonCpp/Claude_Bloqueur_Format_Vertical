#!/usr/bin/env python3
"""Compile la logique de l'appli Android et ses tests dans un dossier temporaire, puis les lance.

Usage : python3 -B tester.py   (rien n'est écrit dans le projet)
"""
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ICI = Path(__file__).resolve().parent
PROJET = ICI.parent.parent
NOYAU = PROJET / "android" / "java" / "fr" / "bloqueur" / "vertical" / "core"


def outil(nom):
    """javac / java : ceux du dossier « outils » de la clé s'il existe, sinon ceux du système."""
    for parent in ICI.parents:
        chemin = parent / "outils" / "jdk21" / "bin" / (nom + (".exe" if os.name == "nt" else ""))
        if chemin.exists():
            return str(chemin)
    trouve = shutil.which(nom)
    if not trouve:
        sys.exit(nom + " introuvable : installer un JDK ou brancher la clé")
    return trouve


def main():
    with tempfile.TemporaryDirectory() as dossier:
        sources = [str(p) for p in sorted(NOYAU.glob("*.java")) + sorted(ICI.glob("*.java"))]
        subprocess.run([outil("javac"), "-encoding", "utf-8", "--release", "11", "-d", dossier, *sources],
                       check=True)
        sys.exit(subprocess.run([outil("java"), "-Dstdout.encoding=UTF-8", "-cp", dossier, "Tests"]).returncode)


if __name__ == "__main__":
    main()
