# Daftar Dayn · دفتر دين

[English](README.md) · [العربية](README.ar.md) · **Français** · [Español](README.es.md) · [Türkçe](README.tr.md)

Une petite application Android **gratuite, open source et hors ligne pour tenir les dettes et remboursements quotidiens d'un commerce ou d'une station-service**. Vous écrivez de courts messages dans un écran de type chat («سامي 75000», «سداد سامي 20000»); l'application tient le registre, vous demande confirmation avant toute saisie ambiguë ou risquée et produit un rapport de clôture quotidien.

Elle est née comme outil personnel d'un comptable de station-service, à la place du cahier papier. Elle a été créée avec l'aide de l'IA (Claude). Elle est partagée pour que d'autres l'essaient et disent ce qu'ils aimeraient y voir.

> **Important : l'interface et les commandes sont en arabe uniquement pour l'instant.** Une interface en français ou en anglais reste une possibilité ; dites-nous si vous la souhaitez.

## Ce qu'elle fait
- Enregistre dettes et remboursements par nom, en livres libanaises (montants entiers ; le dollar n'est qu'un affichage).
- Demande avant de deviner : noms proches, gros montants, trop-perçu, fusion, annulation et clôture exigent une confirmation.
- Journal en ajout seul : rien n'est supprimé, les corrections sont des écritures inverses.
- Rapport de clôture quotidien en fichier texte, et relevé de la caisse d'huiles pour les stations.
- Fonctionne **hors ligne**, ne demande **aucune permission Android**, les données restent sur votre appareil.

## Honnêteté
- C'est un **outil de brouillon/carnet quotidien, pas un logiciel comptable certifié**, **sans aucune garantie** (voir la licence). Vérifiez vous-même les chiffres importants.
- Chaque jour repart de zéro ; exportez votre rapport avant de mettre à jour l'application.
- L'interface Android n'a été testée à la main que sur un seul téléphone ; la logique centrale a ~1 470 vérifications automatiques.

## Compilation et tests
Prérequis : JDK 17, Gradle 8.14.x, Android SDK (API 35).

```bash
gradle :app:testDebugUnitTest
gradle :app:assembleDebug
```
`app/src/main/assets/station_config.txt` contient le taux de change initial et une liste d'huiles ; **ces prix sont des exemples tirés de l'usage de l'auteur. Modifiez-les avant d'utiliser l'application.**

## Vos retours
Ouvrez une **Issue** (bug, idée) ou une **Discussion**. Question utile : *« Que voudriez-vous que l'application fasse et qu'elle ne fait pas ? »*

## Traductions
Les README dans les autres langues ont été rédigés avec l'aide de l'IA et **n'ont pas été relus par des locuteurs natifs**. Les corrections sont les bienvenues.

## Licence et crédit
Sous [licence Apache 2.0](LICENSE). Copyright 2026 Hasan Hamwi (حسن الحموي). Voir [NOTICE](NOTICE).
Le nom et celui de l'auteur ne sont pas concédés comme marque ; l'icône et l'image fournies sont génériques.
