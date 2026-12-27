#!/usr/bin/env python3
"""Single table for interface text. Run to regenerate res/values*/strings.xml."""
import os
from xml.sax.saxutils import escape
T = """
home|Home|Inici|Inicio|Accueil|Start|Home|Hasiera|Inicio
films|Films|Pel·lícules|Películas|Films|Filme|Film|Filmak|Películas
series|Series|Sèries|Series|Séries|Serien|Serie|Telesailak|Series
live|Live|En directe|En directo|En direct|Live|In diretta|Zuzenean|En directo
search|Search|Cerca|Buscar|Rechercher|Suchen|Cerca|Bilatu|Buscar
settings|Settings|Configuració|Ajustes|Réglages|Einstellungen|Impostazioni|Ezarpenak|Axustes
continue_watching|Continue watching|Continua mirant|Seguir viendo|Reprendre la lecture|Weiterschauen|Continua a guardare|Jarraitu ikusten|Seguir vendo
favourites|Favourites|Preferits|Favoritos|Favoris|Favoriten|Preferiti|Gogokoak|Favoritos
favourite_channels|Favourite channels|Canals preferits|Canales favoritos|Chaînes favorites|Lieblingssender|Canali preferiti|Kanal gogokoak|Canles favoritas
recent_films|Recently added films|Pel·lícules afegides fa poc|Películas añadidas recientemente|Films ajoutés récemment|Neu hinzugefügte Filme|Film aggiunti di recente|Gehitutako azken filmak|Películas engadidas recentemente
recent_series|Recently added series|Sèries afegides fa poc|Series añadidas recientemente|Séries ajoutées récemment|Neu hinzugefügte Serien|Serie aggiunte di recente|Gehitutako azken telesailak|Series engadidas recentemente
play|Play|Reprodueix|Reproducir|Lire|Abspielen|Riproduci|Erreproduzitu|Reproducir
resume|Resume|Continua|Continuar|Reprendre|Fortsetzen|Riprendi|Jarraitu|Continuar
start_over|Start over|Des del principi|Desde el principio|Depuis le début|Von vorn|Dall'inizio|Hasieratik|Desde o principio
details|Details|Detalls|Detalles|Détails|Details|Dettagli|Xehetasunak|Detalles
add_favourite|Add to favourites|Afegeix a preferits|Añadir a favoritos|Ajouter aux favoris|Zu Favoriten hinzufügen|Aggiungi ai preferiti|Gehitu gogokoetara|Engadir a favoritos
remove_favourite|Remove from favourites|Treu de preferits|Quitar de favoritos|Retirer des favoris|Aus Favoriten entfernen|Rimuovi dai preferiti|Kendu gogokoetatik|Quitar de favoritos
see_all|See all|Mostra-ho tot|Ver todo|Tout voir|Alle anzeigen|Vedi tutto|Ikusi guztiak|Ver todo
edit_categories|Edit categories|Edita les categories|Editar categorías|Modifier les catégories|Kategorien bearbeiten|Modifica categorie|Editatu kategoriak|Editar categorías
edit_hint|OK shows or hides. Left and right move it up or down.|OK mostra o amaga. Esquerra i dreta la mouen amunt o avall.|OK muestra u oculta. Izquierda y derecha la mueven arriba o abajo.|OK affiche ou masque. Gauche et droite déplacent vers le haut ou le bas.|OK blendet ein oder aus. Links und rechts verschieben nach oben oder unten.|OK mostra o nasconde. Sinistra e destra spostano in su o in giù.|OK sakatuta, erakutsi edo ezkutatu. Ezkerrera eta eskuinera, gora edo behera mugitu.|OK mostra ou oculta. Esquerda e dereita móvena arriba ou abaixo.
hidden|Hidden|Amagada|Oculta|Masquée|Ausgeblendet|Nascosta|Ezkutatuta|Oculta
other|Other|Altres|Otros|Autres|Sonstige|Altro|Besteak|Outros
sort_added|Recently added|Afegides fa poc|Añadidas recientemente|Ajoutés récemment|Neu hinzugefügt|Aggiunti di recente|Gehitutako azkenak|Engadidos recentemente
sort_title|Title|Títol|Título|Titre|Titel|Titolo|Izenburua|Título
sort_year|Year|Any|Año|Année|Jahr|Anno|Urtea|Ano
sort_rating|Rating|Puntuació|Puntuación|Note|Bewertung|Valutazione|Balorazioa|Puntuación
season|Season %d|Temporada %d|Temporada %d|Saison %d|Staffel %d|Stagione %d|%d. denboraldia|Temporada %d
episode|Episode %d|Episodi %d|Episodio %d|Épisode %d|Folge %d|Episodio %d|%d. atala|Episodio %d
season_episode|S%1$d E%2$d|T%1$d E%2$d|T%1$d E%2$d|S%1$d E%2$d|S%1$d F%2$d|S%1$d E%2$d|D%1$d A%2$d|T%1$d E%2$d
cast|Cast|Repartiment|Reparto|Distribution|Besetzung|Cast|Aktoreak|Reparto
director|Director|Direcció|Dirección|Réalisation|Regie|Regia|Zuzendaritza|Dirección
search_hint|Films, series and channels|Pel·lícules, sèries i canals|Películas, series y canales|Films, séries et chaînes|Filme, Serien und Sender|Film, serie e canali|Filmak, telesailak eta kanalak|Películas, series e canles
no_results|Nothing found|No s'ha trobat res|No se ha encontrado nada|Aucun résultat|Nichts gefunden|Nessun risultato|Ez da ezer aurkitu|Non se atopou nada
channels|Channels|Canals|Canales|Chaînes|Sender|Canali|Kanalak|Canles
guide|Guide|Guia|Guía|Guide|Programm|Guida|Gida|Guía
now|Now|Ara|Ahora|Maintenant|Jetzt|Ora|Orain|Agora
next|Next|Després|Después|Ensuite|Danach|Dopo|Hurrengoa|Despois
no_guide|No guide information|Sense informació de guia|Sin información de guía|Aucune information de programme|Keine Programminformationen|Nessuna informazione sui programmi|Ez dago programazio-informaziorik|Sen información da guía
catch_up|Past programmes|Programes anteriors|Programas anteriores|Programmes passés|Vergangene Sendungen|Programmi precedenti|Aurreko saioak|Programas anteriores
watch|Watch|Mira|Ver|Regarder|Ansehen|Guarda|Ikusi|Ver
channel_hint|Hold OK to add or remove a favourite|Mantén premut OK per afegir o treure un preferit|Mantén pulsado OK para añadir o quitar un favorito|Maintenez OK pour ajouter ou retirer un favori|OK gedrückt halten, um Favoriten hinzuzufügen oder zu entfernen|Tieni premuto OK per aggiungere o rimuovere un preferito|Eduki OK sakatuta gogokoa gehitzeko edo kentzeko|Mantén premido OK para engadir ou quitar un favorito
welcome|Welcome to Stream|Benvingut a Stream|Bienvenido a Stream|Bienvenue dans Stream|Willkommen bei Stream|Ti diamo il benvenuto in Stream|Ongi etorri Stream-era|Dámosche a benvida a Stream
choose_login|How do you connect to your provider?|Com et connectes al teu proveïdor?|¿Cómo te conectas a tu proveedor?|Comment vous connectez-vous à votre fournisseur ?|Wie verbindest du dich mit deinem Anbieter?|Come ti colleghi al tuo fornitore?|Nola konektatzen zara zure hornitzailera?|Como te conectas ao teu provedor?
xtream|Xtream Codes|Xtream Codes|Xtream Codes|Xtream Codes|Xtream Codes|Xtream Codes|Xtream Codes|Xtream Codes
xtream_desc|Server, username and password|Servidor, usuari i contrasenya|Servidor, usuario y contraseña|Serveur, identifiant et mot de passe|Server, Benutzername und Passwort|Server, nome utente e password|Zerbitzaria, erabiltzailea eta pasahitza|Servidor, usuario e contrasinal
m3u_link|M3U link|Enllaç M3U|Enlace M3U|Lien M3U|M3U-Link|Link M3U|M3U esteka|Ligazón M3U
m3u_link_desc|A playlist address|L'adreça d'una llista|La dirección de una lista|L'adresse d'une liste de lecture|Die Adresse einer Wiedergabeliste|L'indirizzo di una playlist|Zerrenda baten helbidea|O enderezo dunha lista
m3u_file|M3U file|Fitxer M3U|Archivo M3U|Fichier M3U|M3U-Datei|File M3U|M3U fitxategia|Ficheiro M3U
m3u_file_desc|A playlist stored on this TV|Una llista desada en aquest televisor|Una lista guardada en este televisor|Une liste enregistrée sur ce téléviseur|Eine auf diesem Fernseher gespeicherte Liste|Una playlist salvata su questo televisore|Telebista honetan gordetako zerrenda bat|Unha lista gardada neste televisor
m3u_file_help|Open the .m3u file from a file manager, such as X-plore, and choose Stream. The list is copied into this app.|Obre el fitxer .m3u des d'un gestor de fitxers, com ara X-plore, i tria Stream. La llista es copia dins de l'app.|Abre el archivo .m3u desde un gestor de archivos, como X-plore, y elige Stream. La lista se copia dentro de la app.|Ouvrez le fichier .m3u depuis un gestionnaire de fichiers, comme X-plore, et choisissez Stream. La liste est copiée dans l'application.|Öffne die .m3u-Datei in einem Dateimanager wie X-plore und wähle Stream. Die Liste wird in diese App kopiert.|Apri il file .m3u da un gestore di file, come X-plore, e scegli Stream. La playlist viene copiata nell'app.|Ireki .m3u fitxategia fitxategi-kudeatzaile batetik, X-plore adibidez, eta aukeratu Stream. Zerrenda aplikaziora kopiatzen da.|Abre o ficheiro .m3u desde un xestor de ficheiros, como X-plore, e escolle Stream. A lista cópiase dentro da aplicación.
profile_name|Profile name|Nom del perfil|Nombre del perfil|Nom du profil|Profilname|Nome del profilo|Profilaren izena|Nome do perfil
server|Server address|Adreça del servidor|Dirección del servidor|Adresse du serveur|Serveradresse|Indirizzo del server|Zerbitzariaren helbidea|Enderezo do servidor
username|Username|Usuari|Usuario|Identifiant|Benutzername|Nome utente|Erabiltzailea|Usuario
password|Password|Contrasenya|Contraseña|Mot de passe|Passwort|Password|Pasahitza|Contrasinal
playlist_link|Playlist link|Enllaç de la llista|Enlace de la lista|Lien de la liste|Link zur Wiedergabeliste|Link della playlist|Zerrendaren esteka|Ligazón da lista
guide_link|Guide link (optional)|Enllaç de la guia (opcional)|Enlace de la guía (opcional)|Lien du guide (facultatif)|Link zum Programm (optional)|Link della guida (facoltativo)|Gidaren esteka (aukerakoa)|Ligazón da guía (opcional)
connect|Connect|Connecta|Conectar|Se connecter|Verbinden|Connetti|Konektatu|Conectar
connecting|Connecting…|S'està connectant…|Conectando…|Connexion…|Verbindung wird hergestellt…|Connessione in corso…|Konektatzen…|Conectando…
save|Save|Desa|Guardar|Enregistrer|Speichern|Salva|Gorde|Gardar
use_xtream|This link is an Xtream account. Signing in that way also gives you descriptions, artwork and past programmes.|Aquest enllaç és un compte Xtream. Si hi entres així, també tindràs descripcions, imatges i programes anteriors.|Este enlace es una cuenta Xtream. Si entras así, también tendrás descripciones, imágenes y programas anteriores.|Ce lien correspond à un compte Xtream. En vous connectant ainsi, vous aurez aussi les descriptions, les images et les programmes passés.|Dieser Link gehört zu einem Xtream-Konto. Wenn du dich so anmeldest, bekommst du auch Beschreibungen, Bilder und vergangene Sendungen.|Questo link è un account Xtream. Accedendo in questo modo avrai anche descrizioni, immagini e programmi precedenti.|Esteka hau Xtream kontu bat da. Horrela sartuz gero, deskribapenak, irudiak eta aurreko saioak ere izango dituzu.|Esta ligazón é unha conta Xtream. Se entras así, tamén terás descricións, imaxes e programas anteriores.
use_xtream_yes|Use Xtream|Fes servir Xtream|Usar Xtream|Utiliser Xtream|Xtream verwenden|Usa Xtream|Erabili Xtream|Usar Xtream
use_xtream_no|Keep as playlist|Deixa-ho com a llista|Mantener como lista|Garder comme liste|Als Liste behalten|Mantieni come playlist|Utzi zerrenda gisa|Manter como lista
loading_catalogue|Loading your catalogue. The first time can take a few minutes.|S'està carregant el catàleg. El primer cop pot trigar uns minuts.|Cargando tu catálogo. La primera vez puede tardar unos minutos.|Chargement de votre catalogue. La première fois peut prendre quelques minutes.|Dein Katalog wird geladen. Beim ersten Mal kann das einige Minuten dauern.|Caricamento del catalogo. La prima volta può richiedere qualche minuto.|Katalogoa kargatzen. Lehen aldian minutu batzuk behar izan daitezke.|Cargando o teu catálogo. A primeira vez pode tardar uns minutos.
empty_section|There is nothing here yet|Encara no hi ha res|Todavía no hay nada|Il n'y a encore rien ici|Hier ist noch nichts|Qui non c'è ancora niente|Oraindik ez dago ezer hemen|Aínda non hai nada aquí
retry|Try again|Torna-ho a provar|Reintentar|Réessayer|Erneut versuchen|Riprova|Saiatu berriro|Tentar de novo
back|Back|Enrere|Atrás|Retour|Zurück|Indietro|Atzera|Atrás
cancel|Cancel|Cancel·la|Cancelar|Annuler|Abbrechen|Annulla|Utzi|Cancelar
delete|Delete|Suprimeix|Eliminar|Supprimer|Löschen|Elimina|Ezabatu|Eliminar
delete_profile|Delete “%s”? Its favourites and history are deleted too.|Vols suprimir «%s»? També se'n suprimiran els preferits i l'historial.|¿Eliminar «%s»? También se eliminarán sus favoritos y su historial.|Supprimer « %s » ? Ses favoris et son historique seront aussi supprimés.|„%s“ löschen? Favoriten und Verlauf werden ebenfalls gelöscht.|Eliminare «%s»? Verranno eliminati anche i preferiti e la cronologia.|«%s» ezabatu nahi duzu? Haren gogokoak eta historia ere ezabatuko dira.|Eliminar «%s»? Tamén se eliminarán os seus favoritos e o seu historial.
profiles|Profiles|Perfils|Perfiles|Profils|Profile|Profili|Profilak|Perfís
add_profile|Add profile|Afegeix un perfil|Añadir perfil|Ajouter un profil|Profil hinzufügen|Aggiungi profilo|Gehitu profila|Engadir perfil
in_use|In use|En ús|En uso|Utilisé|In Verwendung|In uso|Erabiltzen|En uso
edit|Edit|Edita|Editar|Modifier|Bearbeiten|Modifica|Editatu|Editar
switch_to|Use this profile|Fes servir aquest perfil|Usar este perfil|Utiliser ce profil|Dieses Profil verwenden|Usa questo profilo|Erabili profil hau|Usar este perfil
not_encrypted|Not encrypted|Sense xifrar|Sin cifrar|Non chiffré|Nicht verschlüsselt|Non cifrato|Zifratu gabe|Sen cifrar
account|Account|Compte|Cuenta|Compte|Konto|Account|Kontua|Conta
expires|Expires on %s|Caduca el %s|Caduca el %s|Expire le %s|Läuft ab: %s|Scade: %s|Iraungitze-data: %s|Caduca o %s
no_expiry|No expiry date|Sense data de caducitat|Sin fecha de caducidad|Sans date d'expiration|Kein Ablaufdatum|Nessuna data di scadenza|Iraungitze-datarik gabe|Sen data de caducidade
connections|Connections allowed: %d|Connexions permeses: %d|Conexiones permitidas: %d|Connexions autorisées : %d|Erlaubte Verbindungen: %d|Connessioni consentite: %d|Baimendutako konexioak: %d|Conexións permitidas: %d
catalogue|Catalogue|Catàleg|Catálogo|Catalogue|Katalog|Catalogo|Katalogoa|Catálogo
refresh_now|Refresh now|Actualitza ara|Actualizar ahora|Actualiser|Jetzt aktualisieren|Aggiorna ora|Eguneratu orain|Actualizar agora
refreshing|Refreshing…|S'està actualitzant…|Actualizando…|Actualisation…|Wird aktualisiert…|Aggiornamento in corso…|Eguneratzen…|Actualizando…
updated|Updated %s|Actualitzat %s|Actualizado %s|Actualisé : %s|Aktualisiert: %s|Ultimo aggiornamento: %s|Eguneratuta: %s|Actualizado: %s
never|Never updated|No s'ha actualitzat mai|Nunca actualizado|Jamais actualisé|Nie aktualisiert|Mai aggiornato|Inoiz eguneratu gabe|Nunca actualizado
playback|Playback|Reproducció|Reproducción|Lecture|Wiedergabe|Riproduzione|Erreprodukzioa|Reprodución
audio_language|Preferred audio|Àudio preferit|Audio preferido|Audio préféré|Bevorzugter Ton|Audio preferito|Audio hobetsia|Audio preferido
subtitle_language|Preferred subtitles|Subtítols preferits|Subtítulos preferidos|Sous-titres préférés|Bevorzugte Untertitel|Sottotitoli preferiti|Azpititulu hobetsiak|Subtítulos preferidos
subtitle_size|Subtitle size|Mida dels subtítols|Tamaño de los subtítulos|Taille des sous-titres|Größe der Untertitel|Dimensione dei sottotitoli|Azpitituluen tamaina|Tamaño dos subtítulos
small|Small|Petita|Pequeño|Petite|Klein|Piccola|Txikia|Pequeno
medium|Medium|Mitjana|Mediano|Moyenne|Mittel|Media|Ertaina|Mediano
large|Large|Gran|Grande|Grande|Groß|Grande|Handia|Grande
original|Original|Original|Original|Original|Original|Originale|Jatorrizkoa|Orixinal
off|Off|Desactivat|Desactivado|Désactivé|Aus|Disattivato|Desaktibatuta|Desactivado
on|On|Activat|Activado|Activé|Ein|Attivato|Aktibatuta|Activado
match_rate|Match the TV refresh rate|Adapta la freqüència del televisor|Adaptar la frecuencia del televisor|Adapter la fréquence du téléviseur|Bildwiederholrate anpassen|Adatta la frequenza del televisore|Egokitu telebistaren maiztasuna|Adaptar a frecuencia do televisor
match_rate_desc|Smoother motion. The screen may go black briefly.|Moviment més fluid. La pantalla pot quedar negra un moment.|Movimiento más fluido. La pantalla puede quedarse negra un momento.|Mouvements plus fluides. L'écran peut devenir noir un instant.|Flüssigere Bewegungen. Der Bildschirm kann kurz schwarz werden.|Movimenti più fluidi. Lo schermo può diventare nero per un attimo.|Mugimendu leunagoa. Pantaila une batez beltz gera daiteke.|Movemento máis fluído. A pantalla pode quedar negra un momento.
always_decode|Always decode audio|Descodifica sempre l'àudio|Decodificar siempre el audio|Toujours décoder l'audio|Ton immer decodieren|Decodifica sempre l'audio|Deskodetu beti audioa|Descodificar sempre o audio
always_decode_desc|Turn on if some films have no sound.|Activa-ho si alguna pel·lícula no té so.|Actívalo si alguna película no tiene sonido.|À activer si certains films n'ont pas de son.|Einschalten, wenn manche Filme keinen Ton haben.|Attiva se alcuni film non hanno audio.|Aktibatu film batzuek soinurik ez badute.|Actívao se algunha película non ten son.
home_shelf|Show on the TV's home screen|Mostra a la pantalla d'inici del televisor|Mostrar en la pantalla de inicio del televisor|Afficher sur l'écran d'accueil du téléviseur|Auf dem Startbildschirm des Fernsehers anzeigen|Mostra nella schermata Home del televisore|Erakutsi telebistaren hasierako pantailan|Mostrar na pantalla de inicio do televisor
home_shelf_desc|Unfinished films and series, and recent channels. The home screen app can read their titles. Never adult content.|Pel·lícules i sèries a mitges, i canals recents. L'aplicació de la pantalla d'inici en pot llegir els títols. Mai contingut per a adults.|Películas y series a medias, y canales recientes. La aplicación de la pantalla de inicio puede leer sus títulos. Nunca contenido para adultos.|Films et séries en cours, et chaînes récentes. L'application d'accueil peut lire leurs titres. Jamais de contenu pour adultes.|Angefangene Filme und Serien sowie zuletzt gesehene Sender. Die Startbildschirm-App kann ihre Titel lesen. Niemals Inhalte für Erwachsene.|Film e serie da finire e canali recenti. L'app della schermata Home può leggerne i titoli. Mai contenuti per adulti.|Amaitu gabeko filmak eta telesailak, eta azken kanalak. Hasierako pantailako aplikazioak haien izenburuak irakur ditzake. Inoiz ez helduentzako edukirik.|Películas e series a medias, e canles recentes. A aplicación da pantalla de inicio pode ler os seus títulos. Nunca contido para adultos.
clear_history|Clear viewing history|Esborra l'historial|Borrar el historial|Effacer l'historique|Verlauf löschen|Cancella la cronologia|Garbitu historia|Borrar o historial
clear_history_ask|Clear everything under “Continue watching” and all watched marks?|Vols esborrar tot el que hi ha a «Continua mirant» i totes les marques de vist?|¿Borrar todo lo que hay en «Seguir viendo» y todas las marcas de visto?|Effacer tout le contenu de « Reprendre la lecture » et toutes les marques de lecture ?|Alles unter „Weiterschauen“ und alle Gesehen-Markierungen löschen?|Cancellare tutto ciò che è in «Continua a guardare» e tutti i segni di visione?|«Jarraitu ikusten» ataleko guztia eta ikusitako marka guztiak ezabatu nahi dituzu?|Borrar todo o que hai en «Seguir vendo» e todas as marcas de visto?
clear|Clear|Esborra|Borrar|Effacer|Löschen|Cancella|Garbitu|Borrar
about|About|Quant a|Acerca de|À propos|Info|Informazioni|Honi buruz|Acerca de
about_text|Stream %s. No ads and no tracking. It connects only to your provider and to the addresses your provider supplies.|Stream %s. Sense anuncis ni seguiment. Només es connecta al teu proveïdor i a les adreces que aquest facilita.|Stream %s. Sin anuncios ni seguimiento. Solo se conecta a tu proveedor y a las direcciones que este facilita.|Stream %s. Sans publicité ni suivi. L'application ne se connecte qu'à votre fournisseur et aux adresses qu'il indique.|Stream %s. Keine Werbung, kein Tracking. Die App verbindet sich nur mit deinem Anbieter und den Adressen, die er angibt.|Stream %s. Niente pubblicità né tracciamento. Si collega solo al tuo fornitore e agli indirizzi che questo indica.|Stream %s. Iragarkirik eta jarraipenik gabe. Zure hornitzailera eta hark emandako helbideetara soilik konektatzen da.|Stream %s. Sen anuncios nin seguimento. Só se conecta ao teu provedor e aos enderezos que este facilita.
audio|Audio|Àudio|Audio|Audio|Ton|Audio|Audioa|Audio
subtitles|Subtitles|Subtítols|Subtítulos|Sous-titres|Untertitel|Sottotitoli|Azpitituluak|Subtítulos
audio_and_subtitles|Audio and subtitles|Àudio i subtítols|Audio y subtítulos|Audio et sous-titres|Ton und Untertitel|Audio e sottotitoli|Audioa eta azpitituluak|Audio e subtítulos
track|Track %d|Pista %d|Pista %d|Piste %d|Spur %d|Traccia %d|%d. pista|Pista %d
next_episode|Next episode|Episodi següent|Episodio siguiente|Épisode suivant|Nächste Folge|Episodio successivo|Hurrengo atala|Episodio seguinte
next_in|Next episode in %d|Episodi següent en %d|Episodio siguiente en %d|Épisode suivant dans %d|Nächste Folge in %d|Prossimo episodio tra %d|Hurrengo atala: %d|Episodio seguinte en %d
audio_unsupported|This audio format cannot be played|Aquest format d'àudio no es pot reproduir|Este formato de audio no se puede reproducir|Ce format audio ne peut pas être lu|Dieses Tonformat kann nicht abgespielt werden|Questo formato audio non può essere riprodotto|Audio-formatu hau ezin da erreproduzitu|Este formato de audio non se pode reproducir
err_unreachable|Can't reach the provider. Check the address and your connection.|No es pot contactar amb el proveïdor. Comprova l'adreça i la connexió.|No se puede contactar con el proveedor. Comprueba la dirección y la conexión.|Impossible de joindre le fournisseur. Vérifiez l'adresse et votre connexion.|Der Anbieter ist nicht erreichbar. Prüfe die Adresse und deine Verbindung.|Impossibile raggiungere il fornitore. Controlla l'indirizzo e la connessione.|Ezin da hornitzailearekin konektatu. Egiaztatu helbidea eta konexioa.|Non se pode contactar co provedor. Comproba o enderezo e a conexión.
err_rejected|The provider didn't accept this username or password.|El proveïdor no ha acceptat l'usuari o la contrasenya.|El proveedor no ha aceptado el usuario o la contraseña.|Le fournisseur a refusé l'identifiant ou le mot de passe.|Der Anbieter hat Benutzername oder Passwort nicht akzeptiert.|Il fornitore non ha accettato il nome utente o la password.|Hornitzaileak ez du erabiltzailea edo pasahitza onartu.|O provedor non aceptou o usuario ou o contrasinal.
err_expired|This account has expired.|Aquest compte ha caducat.|Esta cuenta ha caducado.|Ce compte a expiré.|Dieses Konto ist abgelaufen.|Questo account è scaduto.|Kontu hau iraungi da.|Esta conta caducou.
err_too_many|This account is already in use on another device.|Aquest compte ja s'està fent servir en un altre dispositiu.|Esta cuenta ya se está usando en otro dispositivo.|Ce compte est déjà utilisé sur un autre appareil.|Dieses Konto wird bereits auf einem anderen Gerät verwendet.|Questo account è già in uso su un altro dispositivo.|Kontu hau beste gailu batean erabiltzen ari da.|Esta conta xa se está a usar noutro dispositivo.
err_unavailable|This isn't available right now.|Ara mateix no està disponible.|Ahora mismo no está disponible.|Ce n'est pas disponible pour le moment.|Das ist gerade nicht verfügbar.|Al momento non è disponibile.|Une honetan ez dago erabilgarri.|Agora mesmo non está dispoñible.
err_unsupported|This video format can't be played.|Aquest format de vídeo no es pot reproduir.|Este formato de vídeo no se puede reproducir.|Ce format vidéo ne peut pas être lu.|Dieses Videoformat kann nicht abgespielt werden.|Questo formato video non può essere riprodotto.|Bideo-formatu hau ezin da erreproduzitu.|Este formato de vídeo non se pode reproducir.
err_bad_data|The provider sent something unexpected.|El proveïdor ha enviat una resposta inesperada.|El proveedor ha enviado una respuesta inesperada.|Le fournisseur a envoyé une réponse inattendue.|Der Anbieter hat eine unerwartete Antwort gesendet.|Il fornitore ha inviato una risposta inattesa.|Hornitzaileak ustekabeko erantzun bat bidali du.|O provedor enviou unha resposta inesperada.
err_empty|The provider sent an empty list, so the previous one was kept.|El proveïdor ha enviat una llista buida i s'ha conservat l'anterior.|El proveedor ha enviado una lista vacía y se ha conservado la anterior.|Le fournisseur a envoyé une liste vide ; la précédente a été conservée.|Der Anbieter hat eine leere Liste gesendet, daher wurde die vorherige behalten.|Il fornitore ha inviato una lista vuota, quindi è stata mantenuta la precedente.|Hornitzaileak zerrenda huts bat bidali du, eta aurrekoa gorde da.|O provedor enviou unha lista baleira e conservouse a anterior.
"""
# Column order in the table above, after the name.
LANGUAGES = ("", "ca", "es", "fr", "de", "it", "eu", "gl")
res = os.path.join(os.path.dirname(__file__), "../app/src/main/res")
rows = [l.split("|") for l in T.strip().splitlines()]
assert all(len(r) == len(LANGUAGES) + 1 for r in rows), [r[0] for r in rows if len(r) != len(LANGUAGES) + 1]
for n, code in enumerate(LANGUAGES, 1):
    folder = f"{res}/values" + (f"-{code}" if code else "")
    os.makedirs(folder, exist_ok=True)
    with open(f"{folder}/strings.xml", "w") as f:
        f.write('<resources>\n' + ('    <string name="app_name" translatable="false">Stream</string>\n' if not code else ""))
        for r in rows: f.write(f'    <string name="{r[0]}">{escape(r[n], {chr(39): chr(92) + chr(39)})}</string>\n')
        f.write("</resources>\n")
print(len(rows), "strings in", len(LANGUAGES), "languages")
