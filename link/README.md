# Module `:link` — liaison émetteur → récepteur

L'**émetteur** (téléphone discret du magicien) envoie le choix secret au **récepteur** (téléphone qui joue la vidéo de base). Paquet `com.vals34.magic.link`.

## Utilisation (pour `:app`)

```kotlin
// Récepteur
val discovery = NsdDiscovery.withUdpFallback(context)          // NSD + broadcast UDP
val receiver = TcpReceiverEndpoint(ReceiverConfig(), discovery)
val pairing = receiver.start()                                 // code 6 chiffres + QR
imageView.setImageBitmap(PairingQr.bitmap(pairing))            // afficher pairing.code à côté
receiver.predictions.collect { p -> /* rendu */ receiver.publishStatus(ReceiverStatus.Rendering(0.3f)) }
// … publishStatus(Ready), puis publishStatus(Playing)

// Émetteur
val emitter = TcpEmitterEndpoint(EmitterConfig(), NsdDiscovery.withUdpFallback(context))
scanLauncher.launch(PairingQr.scanOptions())                   // registerForActivityResult(ScanContract())
emitter.connect(PairingQr.parseScan(result.contents)!!)        // ou emitter.connectByCode("123456")
emitter.send(Prediction(PredictionRules.newId(), listOf(SlotContent(0, ContentType.CARD, "QH"))))
emitter.delivery.collect { /* Sending → Acked → Rendering x % → Ready (vibrer) → Playing */ }
```

Saisie d'IP manuelle (dernier recours) : `emitter.connect(PairingInfo(ip, port, code, LinkCrypto.secretFromCode(code)))`.

## Protocole

- TCP, une trame JSON par ligne (≤ 4096 caractères), port 8742 (ou port libre si occupé ; annoncé par QR/NSD/UDP).
- Chaque ligne est signée : dernier champ `"sig"` = base64url(HMAC-SHA256(secret, octets du JSON sans `sig`)).
- Trames : `hello` (émetteur, nonce) → `welcome` (récepteur, renvoie le nonce, donne un `sid` de session et le dernier statut) → `pred` / `ack` (ok ou refus motivé) / `status` (idle, rendering x, ready, playing, error) / `ping` / `pong` / `bye` (remplacé par un autre émetteur).
- **Anti-rejeu** sans dépendre des horloges : `sid` de session + `seq` strictement croissant par sens ; une trame rejouée coupe la connexion. Les prédictions sont dédupliquées par `id` (un renvoi après reconnexion est ré-acquitté, pas ré-joué).
- **Reconnexion automatique** côté émetteur (ping 3 s, backoff 250 ms → 5 s) ; `send` réessaie jusqu'à 3 fois sur la connexion suivante.
- Un seul émetteur actif : un nouvel émetteur authentifié remplace l'ancien, qui reçoit `bye` et ne se reconnecte pas.

## Appairage et sécurité

- **QR** : `magic://host:port?c=123456&k=<secret base64url>`.
- **Code à 6 chiffres** : découverte NSD `_magicaruco._tcp` (nom `magic-<tag>`, tag = HMAC du code, le code n'est pas diffusé en clair) + broadcast UDP port 8743 ; secret = PBKDF2-HMAC-SHA256(code, 20 000 itérations).
- Limite assumée du mode code : 10⁶ codes, donc quelqu'un qui capte une trame sur le même réseau peut retrouver le code hors ligne. Pour un spectacle c'est suffisant ; pour plus de sûreté : `ReceiverConfig(codePairing = false)` → secret aléatoire de 256 bits, QR obligatoire.

## Réseau du lieu qui isole les clients

1. **Partage de connexion de l'émetteur** (conseillé) : le récepteur se connecte au point d'accès du téléphone émetteur. Le récepteur écoute sur toutes les interfaces ; l'émetteur diffuse l'UDP sur toutes les adresses de broadcast (interfaces `ap*`, `swlan*`, `softap*` comprises) et NSD fonctionne sur le hotspot. Aucune donnée mobile n'est consommée (trafic local).
2. Partage de connexion du récepteur : même chose dans l'autre sens.
3. **Wi-Fi Direct** (option, non implémentée) : `WifiP2pManager` crée un groupe avec une interface `p2p-*` (le propriétaire du groupe est en 192.168.49.1) ; le transport TCP de ce module marche tel quel dessus. Coûts : permission `NEARBY_WIFI_DEVICES` (API 33+) ou localisation avant, invitation à accepter sur l'autre téléphone, comportement variable selon les fabricants. Le hotspot fait la même chose plus simplement, donc on ne l'ajoute que si un vrai téléphone en a besoin.
4. **SMS** en dernier recours (ci-dessous).

Sur certains téléphones, les broadcasts sont filtrés écran éteint : `NsdDiscovery.acquireMulticastLock(context)` pendant le mode show.

## SMS de secours

- Format : `MA1 0:C:QH 1:T:Tour%20Eiffel i=<id> t=<secondes base36> s=<HMAC 64 bits>` (espaces et `%` encodés en %XX). Exemple sans signature : `MA1 0:C:QH 1:T:Paris`.
- Récepteur : `receiver.deliverFromSms(body)` vérifie la signature (secret d'appairage), la fenêtre de temps (30 min, 5 min dans le futur au plus) et l'identifiant (jamais vu). La liste blanche d'expéditeurs se fait dans l'app (`SmsChannel.isAllowed`).
- Émetteur : `SmsChannel.send(context, numéro, body)` envoie directement si `SEND_SMS` est accordée, sinon ouvre l'appli SMS avec le message pré-rempli (`ACTION_SENDTO`, aucune permission).
- **Politique Google Play** : `SEND_SMS`, `RECEIVE_SMS` et `READ_SMS` sont des permissions restreintes, réservées à l'appli SMS par défaut ou à des exceptions déclarées dans la Play Console. `:link` ne les déclare donc pas. L'app ne doit les ajouter que dans la variante distribuée hors Play (APK GitHub) ; la variante Play utilise l'intent d'envoi et, côté récepteur, un collage manuel du texte reçu.

## Réutilisé (et licences)

| Brique | Licence | Usage |
|---|---|---|
| zxing-android-embedded 4.3.0 (journeyapps) + ZXing core | Apache-2.0 | génération du QR (`BarcodeEncoder`), options de scan ; ZXing core aussi dans les tests (encodage/décodage d'un vrai QR) |
| Android `NsdManager` (mDNS / DNS-SD) | plateforme Android | découverte par code |
| `javax.crypto` (HMAC-SHA256, PBKDF2) et `SecureRandom` | plateforme Java/Android | signature, dérivation, nonces |
| kotlinx.serialization-json, kotlinx.coroutines | Apache-2.0 | JSON, Flow, sockets asynchrones |
| `LocalNetworkServer`, `SmsReceiver`, `PredictionParser` de la 0.5.1 (ce dépôt, MIT) | MIT | lecture de ligne bornée, timeouts, liste blanche d'expéditeurs, parseur SMS strict |

Le format de ligne signée suit le même principe que JWS (signature des octets exacts, sans canonicalisation).

## Tests

- JVM (`./gradlew :link:testDebugUnitTest`) : codec et QR (y compris encodage/décodage d'un vrai QR avec ZXing), HMAC, refus des falsifications, règles de contenu, SMS (aller-retour, signature, malformés, anti-rejeu), machine à états de livraison, et intégration réelle émetteur + récepteur sur sockets en boucle locale (ack, statuts, mauvais secret, coupure puis reconnexion, redémarrage du récepteur, déduplication, découverte UDP par code, rejeu refusé, ligne trop longue, ancien protocole refusé, remplacement d'émetteur, SMS).
- Appareil / émulateur (`connectedDebugAndroidTest`, job CI « emulator ») : émetteur et récepteur dans le même test, connexion par code via NSD réel, génération du QR, PBKDF2 disponible.
