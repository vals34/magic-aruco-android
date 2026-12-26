package com.vals34.magic

/**
 * Affichage unique d'un marqueur : l'identifiant ArUco 0..3 devient « Marqueur 1 »..« Marqueur 4 ».
 * Affichage seulement : identifiants ArUco, fichiers enregistrés et protocole ne changent pas.
 */
fun markerLabel(id: Int): String = "Marqueur ${id + 1}"

/** Ligne d'aide pour les feuilles déjà imprimées avec l'ancien affichage « ID n ». */
const val OLD_SHEET_LEGEND = "Feuille déjà imprimée : ID 0 = Marqueur 1, ID 1 = Marqueur 2, ID 2 = Marqueur 3, ID 3 = Marqueur 4."
