"""The guide to a folder on another computer: /server/ and /es/server/. The Linux steps were followed word for word on a clean Ubuntu 24.04.
A step is text, or a list of lines to type. `code` and **bold** as in Markdown."""
import re

USER = ["net user stream * /add"]
LINUX = ["sudo apt install -y samba", "sudo useradd -M -s /usr/sbin/nologin stream", "sudo smbpasswd -a stream"]
CONF = ["sudo nano /etc/samba/smb.conf"]
SHARE = ["[Films]", "path = /home/anna/Films", "read only = yes", "valid users = stream", "force user = anna"]
START = ["sudo systemctl restart smbd"]
WALL = ["sudo ufw allow from 192.168.0.0/16 to any port 445 proto tcp"]
ADDRESS = ["hostname -I"]

# title, description, lead; Windows; the drawing of its window; Linux; Mac and NAS; in Stream; if it does not work; safety.
SERVER = {
"en": dict(title="Your films in Stream", desc="How to share a folder of films from Windows, Linux, a Mac or a NAS, and play it in Stream on your TV or phone.",
 lead="Your films stay on your computer. You share their folder on your home network, and Stream plays them on the TV or the phone. It takes about five minutes, once.",
 win=("Windows 10 and 11", ["Right-click the Start button and open **Terminal (Admin)**, or PowerShell as administrator. This makes a user just for Stream, and asks for a password. Nothing appears while you type it:", USER,
  "Right-click the folder with your films: **Properties > Sharing > Share…** Type `stream`, press **Add**, leave **Read** beside it and press **Share**.", None,
  "Open **Settings > Network & internet**, then your network's properties, and choose **Private network**. On a public one, Windows hides the folder.",
  "Write down the computer's name, in **Settings > System > About**. Now go to the TV."]),
 pic=("Network access", "Name", "Permission level", "You", "Owner", "Read", "Share"),
 lin=("Linux", ["On Ubuntu or Debian. This installs Samba and makes a user just for Stream. The last line asks for a password:", LINUX, "Open Samba's settings:", CONF,
  "Add this at the end, with your own folder, and your own user name instead of `anna`. Save with Ctrl+O, Enter, Ctrl+X:", SHARE, "Start it again:", START,
  "Only if you use the ufw firewall. If your addresses do not begin with 192.168, change that part:", WALL, "The first number is the computer's address. Write it down and go to the TV:", ADDRESS]),
 mac=("Mac or NAS", ["**Mac:** in System Settings > Users & Groups, add a user of the kind “Sharing Only”. In General > Sharing, turn on File Sharing, press the ⓘ beside it, add your folder and give that user “Read Only”. Under Options, turn the user on for Windows file sharing.",
  "**NAS:** in its settings page, make a new user, give it read-only access to the shared folder, and check that SMB is on, version 2 or later."]),
 app=("In Stream", ["Choose **{add_profile} > {my_files}**, then **{place_server}**.", 1, "Pick your computer. If it is not in the list, which is common with Windows, type its name or address.", "Type the user `stream` and its password.", "Choose the shared folder, open the folder you want, and press **{place_use}**. Your films appear in a moment.", 2]),
 bad=("It does not work", [("The computer cannot be reached", "Is it on, and not asleep? In its power settings, stop it from sleeping while it is plugged in. Is the TV on the same network, and not on the guest Wi-Fi? Try the address instead of the name: `ipconfig` in Windows, `hostname -I` in Linux."),
  ("Still nothing on Windows", "The network has to be private. If you have another antivirus or firewall, allow file sharing in it for your home network."),
  ("The login is not accepted", "Use the user `stream`, not your own, and mind capital letters. A PIN for Windows is not a password. To set a new one: `net user stream *` in Windows, `sudo smbpasswd stream` in Linux."),
  ("“SMB 1” appears", "The computer only offers an old way of sharing that is not safe. Turn on SMB 2 or 3 in its settings."),
  ("It stops or stutters", "Large films need good Wi-Fi. A cable to the computer or the TV helps most.")]),
 safe=("Keep it at home", "Never open port 445 to the internet in your router. Stream does not need it. It only reads: it cannot change or delete your files, and the user you made can only read that folder.")),
"es": dict(title="Tus películas en Stream", desc="Cómo compartir una carpeta de películas desde Windows, Linux, un Mac o un NAS y verla en Stream en la tele o el móvil.",
 lead="Tus películas se quedan en tu ordenador. Compartes su carpeta en la red de casa y Stream las reproduce en la tele o el móvil. Son unos cinco minutos, una sola vez.",
 win=("Windows 10 y 11", ["Haz clic derecho en el botón Inicio y abre **Terminal (Administrador)**, o PowerShell como administrador. Esto crea un usuario solo para Stream y pide una contraseña. Al escribirla no se ve nada:", USER,
  "Clic derecho en la carpeta de las películas: **Propiedades > Compartir > Compartir…** Escribe `stream`, pulsa **Agregar**, deja **Lectura** a su lado y pulsa **Compartir**.", None,
  "Abre **Configuración > Red e Internet**, luego las propiedades de tu red, y elige **Red privada**. En una pública, Windows esconde la carpeta.",
  "Apunta el nombre del ordenador, en **Configuración > Sistema > Información**. Ahora ve a la tele."]),
 pic=("Acceso a la red", "Nombre", "Nivel de permiso", "Tú", "Propietario", "Lectura", "Compartir"),
 lin=("Linux", ["En Ubuntu o Debian. Esto instala Samba y crea un usuario solo para Stream. La última línea pide una contraseña:", LINUX, "Abre los ajustes de Samba:", CONF,
  "Añade esto al final, con tu carpeta y tu nombre de usuario en lugar de `anna`. Guarda con Ctrl+O, Intro, Ctrl+X:", SHARE, "Reinícialo:", START,
  "Solo si usas el cortafuegos ufw. Si tus direcciones no empiezan por 192.168, cambia esa parte:", WALL, "El primer número es la dirección del ordenador. Apúntala y ve a la tele:", ADDRESS]),
 mac=("Mac o NAS", ["**Mac:** en Ajustes del Sistema > Usuarios y grupos, añade un usuario de tipo “Solo compartir”. En General > Compartir, activa Compartir archivos, pulsa la ⓘ de al lado, añade tu carpeta y da a ese usuario “Solo lectura”. En Opciones, actívalo para compartir archivos con Windows.",
  "**NAS:** en su página de ajustes, crea un usuario nuevo, dale acceso de solo lectura a la carpeta compartida y comprueba que SMB esté activado, versión 2 o posterior."]),
 app=("En Stream", ["Elige **{add_profile} > {my_files}** y luego **{place_server}**.", 1, "Escoge tu ordenador. Si no sale en la lista, algo habitual con Windows, escribe su nombre o dirección.", "Escribe el usuario `stream` y su contraseña.", "Elige la carpeta compartida, abre la que quieras y pulsa **{place_use}**. Tus películas aparecen enseguida.", 2]),
 bad=("No funciona", [("No se llega al ordenador", "¿Está encendido y no en suspensión? En sus ajustes de energía, evita que se suspenda mientras está enchufado. ¿La tele está en la misma red, y no en el Wi-Fi de invitados? Prueba con la dirección en vez del nombre: `ipconfig` en Windows, `hostname -I` en Linux."),
  ("Sigue sin ir en Windows", "La red tiene que ser privada. Si tienes otro antivirus o cortafuegos, permite en él compartir archivos en la red de casa."),
  ("No acepta los datos", "Usa el usuario `stream`, no el tuyo, y cuidado con las mayúsculas. El PIN de Windows no es una contraseña. Para poner una nueva: `net user stream *` en Windows, `sudo smbpasswd stream` en Linux."),
  ("Sale “SMB 1”", "El ordenador solo ofrece una forma antigua de compartir que no es segura. Activa SMB 2 o 3 en sus ajustes."),
  ("Se para o va a saltos", "Las películas grandes necesitan un buen Wi-Fi. Lo que más ayuda es conectar por cable el ordenador o la tele.")]),
 safe=("Que no salga de casa", "Nunca abras el puerto 445 a internet en tu router. Stream no lo necesita. Solo lee: no puede cambiar ni borrar tus archivos, y el usuario que has creado solo puede leer esa carpeta.")),
"ca": dict(title="Les teves pel·lícules a Stream", desc="Com compartir una carpeta de pel·lícules des de Windows, Linux, un Mac o un NAS i veure-la a Stream a la tele o al mòbil.",
 lead="Les teves pel·lícules es queden a l'ordinador. En comparteixes la carpeta a la xarxa de casa i Stream les reprodueix a la tele o al mòbil. Són uns cinc minuts, un sol cop.",
 win=("Windows 10 i 11", ["Fes clic dret al botó Inici i obre **Terminal (Administrador)**, o PowerShell com a administrador. Això crea un usuari només per a Stream i demana una contrasenya. Mentre l'escrius no es veu res:", USER,
  "Clic dret a la carpeta de les pel·lícules: **Propietats > Compartició > Comparteix…** Escriu `stream`, prem **Afegeix**, deixa **Lectura** al costat i prem **Comparteix**.", None,
  "Obre **Configuració > Xarxa i Internet**, després les propietats de la teva xarxa, i tria **Xarxa privada**. En una de pública, Windows amaga la carpeta.",
  "Apunta el nom de l'ordinador, a **Configuració > Sistema > Informació**. Ara ves a la tele."]),
 pic=("Accés a la xarxa", "Nom", "Nivell de permís", "Tu", "Propietari", "Lectura", "Comparteix"),
 lin=("Linux", ["A Ubuntu o Debian. Això instal·la Samba i crea un usuari només per a Stream. L'última línia demana una contrasenya:", LINUX, "Obre la configuració de Samba:", CONF,
  "Afegeix això al final, amb la teva carpeta i el teu nom d'usuari en lloc d'`anna`. Desa amb Ctrl+O, Retorn, Ctrl+X:", SHARE, "Reinicia'l:", START,
  "Només si fas servir el tallafoc ufw. Si les teves adreces no comencen per 192.168, canvia aquesta part:", WALL, "El primer número és l'adreça de l'ordinador. Apunta-la i ves a la tele:", ADDRESS]),
 mac=("Mac o NAS", ["**Mac:** a Configuració del Sistema > Usuaris i grups, afegeix un usuari del tipus «Només compartir». A General > Compartir, activa la compartició d'arxius, prem la ⓘ del costat, afegeix la teva carpeta i dona a aquest usuari «Només lectura». A Opcions, activa'l per compartir arxius amb Windows.",
  "**NAS:** a la seva pàgina de configuració, crea un usuari nou, dona-li accés de només lectura a la carpeta compartida i comprova que SMB estigui activat, versió 2 o posterior."]),
 app=("A Stream", ["Tria **{add_profile} > {my_files}** i després **{place_server}**.", 1, "Escull el teu ordinador. Si no surt a la llista, cosa habitual amb Windows, escriu-ne el nom o l'adreça.", "Escriu l'usuari `stream` i la seva contrasenya.", "Tria la carpeta compartida, obre la que vulguis i prem **{place_use}**. Les teves pel·lícules apareixen de seguida.", 2]),
 bad=("No funciona", [("No s'arriba a l'ordinador", "Està engegat i no en repòs? A la configuració d'energia, evita que s'adormi mentre està endollat. La tele és a la mateixa xarxa, i no al Wi-Fi de convidats? Prova amb l'adreça en comptes del nom: `ipconfig` a Windows, `hostname -I` a Linux."),
  ("Encara res a Windows", "La xarxa ha de ser privada. Si tens un altre antivirus o tallafoc, permet-hi compartir fitxers a la xarxa de casa."),
  ("No accepta les dades", "Fes servir l'usuari `stream`, no el teu, i vigila les majúscules. El PIN de Windows no és una contrasenya. Per posar-ne una de nova: `net user stream *` a Windows, `sudo smbpasswd stream` a Linux."),
  ("Surt «SMB 1»", "L'ordinador només ofereix una manera antiga de compartir que no és segura. Activa SMB 2 o 3 a la seva configuració."),
  ("S'atura o va a salts", "Les pel·lícules grans necessiten un bon Wi-Fi. El que més ajuda és connectar per cable l'ordinador o la tele.")]),
 safe=("Que no surti de casa", "No obris mai el port 445 a internet al teu encaminador. Stream no el necessita. Només llegeix: no pot canviar ni esborrar els teus fitxers, i l'usuari que has creat només pot llegir aquella carpeta.")),
"fr": dict(title="Vos films dans Stream", desc="Comment partager un dossier de films depuis Windows, Linux, un Mac ou un NAS et le lire dans Stream sur la télé ou le téléphone.",
 lead="Vos films restent sur votre ordinateur. Vous partagez leur dossier sur le réseau de la maison, et Stream les lit sur la télé ou le téléphone. Comptez cinq minutes, une seule fois.",
 win=("Windows 10 et 11", ["Clic droit sur le bouton Démarrer, puis ouvrez **Terminal (administrateur)**, ou PowerShell en tant qu'administrateur. Cette ligne crée un utilisateur réservé à Stream et demande un mot de passe. Rien ne s'affiche pendant la saisie :", USER,
  "Clic droit sur le dossier des films : **Propriétés > Partage > Partager…** Tapez `stream`, appuyez sur **Ajouter**, laissez **Lecture** à côté et appuyez sur **Partager**.", None,
  "Ouvrez **Paramètres > Réseau et Internet**, puis les propriétés de votre réseau, et choisissez **Réseau privé**. Sur un réseau public, Windows cache le dossier.",
  "Notez le nom de l'ordinateur, dans **Paramètres > Système > Informations système**. Passez maintenant à la télé."]),
 pic=("Accès réseau", "Nom", "Niveau d'autorisation", "Vous", "Propriétaire", "Lecture", "Partager"),
 lin=("Linux", ["Sur Ubuntu ou Debian. Ceci installe Samba et crée un utilisateur réservé à Stream. La dernière ligne demande un mot de passe :", LINUX, "Ouvrez les réglages de Samba :", CONF,
  "Ajoutez ceci à la fin, avec votre dossier et votre nom d'utilisateur à la place de `anna`. Enregistrez avec Ctrl+O, Entrée, Ctrl+X :", SHARE, "Redémarrez-le :", START,
  "Seulement si vous utilisez le pare-feu ufw. Si vos adresses ne commencent pas par 192.168, changez cette partie :", WALL, "Le premier nombre est l'adresse de l'ordinateur. Notez-la et passez à la télé :", ADDRESS]),
 mac=("Mac ou NAS", ["**Mac :** dans Réglages Système > Utilisateurs et groupes, ajoutez un utilisateur de type « Partage uniquement ». Dans Général > Partage, activez le partage de fichiers, appuyez sur ⓘ à côté, ajoutez votre dossier et donnez à cet utilisateur « Lecture seulement ». Dans Options, activez-le pour le partage de fichiers Windows.",
  "**NAS :** dans sa page de réglages, créez un utilisateur, donnez-lui un accès en lecture seule au dossier partagé et vérifiez que SMB est activé, en version 2 ou plus."]),
 app=("Dans Stream", ["Choisissez **{add_profile} > {my_files}**, puis **{place_server}**.", 1, "Choisissez votre ordinateur. S'il n'est pas dans la liste, ce qui est courant avec Windows, tapez son nom ou son adresse.", "Tapez l'utilisateur `stream` et son mot de passe.", "Choisissez le dossier partagé, ouvrez celui que vous voulez et appuyez sur **{place_use}**. Vos films apparaissent aussitôt.", 2]),
 bad=("Ça ne marche pas", [("L'ordinateur est injoignable", "Est-il allumé, et pas en veille ? Dans ses réglages d'alimentation, empêchez la veille quand il est branché. La télé est-elle sur le même réseau, et pas sur le Wi-Fi invité ? Essayez l'adresse à la place du nom : `ipconfig` sous Windows, `hostname -I` sous Linux."),
  ("Toujours rien sous Windows", "Le réseau doit être privé. Si vous avez un autre antivirus ou pare-feu, autorisez-y le partage de fichiers sur le réseau de la maison."),
  ("Les identifiants sont refusés", "Utilisez l'utilisateur `stream`, pas le vôtre, et attention aux majuscules. Le code PIN de Windows n'est pas un mot de passe. Pour en définir un nouveau : `net user stream *` sous Windows, `sudo smbpasswd stream` sous Linux."),
  ("« SMB 1 » s'affiche", "L'ordinateur ne propose qu'un ancien mode de partage qui n'est pas sûr. Activez SMB 2 ou 3 dans ses réglages."),
  ("Ça s'arrête ou ça saccade", "Les gros films demandent un bon Wi-Fi. Le plus efficace : relier l'ordinateur ou la télé par câble.")]),
 safe=("Que ça reste à la maison", "N'ouvrez jamais le port 445 à Internet dans votre box. Stream n'en a pas besoin. Il ne fait que lire : il ne peut ni modifier ni supprimer vos fichiers, et l'utilisateur créé ne peut que lire ce dossier.")),
"it": dict(title="I tuoi film in Stream", desc="Come condividere una cartella di film da Windows, Linux, un Mac o un NAS e guardarla in Stream sulla TV o sul telefono.",
 lead="I tuoi film restano sul computer. Condividi la loro cartella nella rete di casa e Stream li riproduce sulla TV o sul telefono. Bastano cinque minuti, una volta sola.",
 win=("Windows 10 e 11", ["Clic destro sul pulsante Start e apri **Terminale (Amministratore)**, o PowerShell come amministratore. Questa riga crea un utente solo per Stream e chiede una password. Mentre la scrivi non si vede nulla:", USER,
  "Clic destro sulla cartella dei film: **Proprietà > Condivisione > Condividi…** Scrivi `stream`, premi **Aggiungi**, lascia **Lettura** accanto e premi **Condividi**.", None,
  "Apri **Impostazioni > Rete e Internet**, poi le proprietà della tua rete, e scegli **Rete privata**. In una pubblica, Windows nasconde la cartella.",
  "Annota il nome del computer, in **Impostazioni > Sistema > Informazioni**. Ora vai alla TV."]),
 pic=("Accesso alla rete", "Nome", "Livello di autorizzazione", "Tu", "Proprietario", "Lettura", "Condividi"),
 lin=("Linux", ["Su Ubuntu o Debian. Questo installa Samba e crea un utente solo per Stream. L'ultima riga chiede una password:", LINUX, "Apri le impostazioni di Samba:", CONF,
  "Aggiungi questo alla fine, con la tua cartella e il tuo nome utente al posto di `anna`. Salva con Ctrl+O, Invio, Ctrl+X:", SHARE, "Riavvialo:", START,
  "Solo se usi il firewall ufw. Se i tuoi indirizzi non iniziano con 192.168, cambia quella parte:", WALL, "Il primo numero è l'indirizzo del computer. Annotalo e vai alla TV:", ADDRESS]),
 mac=("Mac o NAS", ["**Mac:** in Impostazioni di Sistema > Utenti e gruppi, aggiungi un utente di tipo “Solo condivisione”. In Generali > Condivisione, attiva la condivisione file, premi la ⓘ accanto, aggiungi la tua cartella e dai a quell'utente “Sola lettura”. In Opzioni, attivalo per la condivisione file di Windows.",
  "**NAS:** nella sua pagina delle impostazioni, crea un nuovo utente, dagli accesso in sola lettura alla cartella condivisa e controlla che SMB sia attivo, versione 2 o successiva."]),
 app=("In Stream", ["Scegli **{add_profile} > {my_files}**, poi **{place_server}**.", 1, "Scegli il tuo computer. Se non è nell'elenco, cosa comune con Windows, scrivi il suo nome o indirizzo.", "Scrivi l'utente `stream` e la sua password.", "Scegli la cartella condivisa, apri quella che vuoi e premi **{place_use}**. I tuoi film appaiono subito.", 2]),
 bad=("Non funziona", [("Il computer non è raggiungibile", "È acceso e non in sospensione? Nelle impostazioni di alimentazione, evita che si sospenda quando è collegato alla corrente. La TV è sulla stessa rete, e non sul Wi-Fi ospiti? Prova l'indirizzo invece del nome: `ipconfig` in Windows, `hostname -I` in Linux."),
  ("Ancora niente su Windows", "La rete deve essere privata. Se hai un altro antivirus o firewall, consenti lì la condivisione file nella rete di casa."),
  ("Non accetta le credenziali", "Usa l'utente `stream`, non il tuo, e attenzione alle maiuscole. Il PIN di Windows non è una password. Per impostarne una nuova: `net user stream *` in Windows, `sudo smbpasswd stream` in Linux."),
  ("Compare “SMB 1”", "Il computer offre solo un vecchio modo di condividere che non è sicuro. Attiva SMB 2 o 3 nelle sue impostazioni."),
  ("Si ferma o va a scatti", "I film grandi richiedono un buon Wi-Fi. La cosa più utile è collegare via cavo il computer o la TV.")]),
 safe=("Che resti in casa", "Non aprire mai la porta 445 a internet nel router. A Stream non serve. Legge soltanto: non può modificare o eliminare i tuoi file, e l'utente che hai creato può solo leggere quella cartella.")),
"de": dict(title="Deine Filme in Stream", desc="So gibst du einen Filmordner von Windows, Linux, einem Mac oder NAS frei und schaust ihn in Stream auf dem Fernseher oder Handy.",
 lead="Deine Filme bleiben auf deinem Computer. Du gibst ihren Ordner im Heimnetz frei, und Stream spielt sie auf dem Fernseher oder Handy. Das dauert etwa fünf Minuten, einmalig.",
 win=("Windows 10 und 11", ["Rechtsklick auf den Startknopf und **Terminal (Administrator)** öffnen, oder PowerShell als Administrator. Diese Zeile legt einen Benutzer nur für Stream an und fragt nach einem Passwort. Beim Tippen ist nichts zu sehen:", USER,
  "Rechtsklick auf den Filmordner: **Eigenschaften > Freigabe > Freigabe…** Tippe `stream`, drücke **Hinzufügen**, lass **Lesen** daneben stehen und drücke **Freigabe**.", None,
  "Öffne **Einstellungen > Netzwerk und Internet**, dann die Eigenschaften deines Netzwerks, und wähle **Privates Netzwerk**. In einem öffentlichen versteckt Windows den Ordner.",
  "Notiere den Namen des Computers, unter **Einstellungen > System > Info**. Weiter geht es am Fernseher."]),
 pic=("Netzwerkzugriff", "Name", "Berechtigungsebene", "Du", "Besitzer", "Lesen", "Freigabe"),
 lin=("Linux", ["Unter Ubuntu oder Debian. Das installiert Samba und legt einen Benutzer nur für Stream an. Die letzte Zeile fragt nach einem Passwort:", LINUX, "Öffne die Einstellungen von Samba:", CONF,
  "Füge das am Ende hinzu, mit deinem Ordner und deinem Benutzernamen statt `anna`. Speichere mit Strg+O, Enter, Strg+X:", SHARE, "Starte es neu:", START,
  "Nur wenn du die Firewall ufw benutzt. Beginnen deine Adressen nicht mit 192.168, ändere diesen Teil:", WALL, "Die erste Zahl ist die Adresse des Computers. Notiere sie und geh zum Fernseher:", ADDRESS]),
 mac=("Mac oder NAS", ["**Mac:** Füge in Systemeinstellungen > Benutzer:innen & Gruppen einen Benutzer der Art „Nur Freigabe“ hinzu. Schalte unter Allgemein > Freigaben die Dateifreigabe ein, drücke daneben auf ⓘ, füge deinen Ordner hinzu und gib diesem Benutzer „Nur Lesen“. Schalte ihn unter Optionen für die Windows-Dateifreigabe ein.",
  "**NAS:** Lege auf der Einstellungsseite einen neuen Benutzer an, gib ihm nur Leserechte für den freigegebenen Ordner und prüfe, ob SMB eingeschaltet ist, Version 2 oder neuer."]),
 app=("In Stream", ["Wähle **{add_profile} > {my_files}**, dann **{place_server}**.", 1, "Wähle deinen Computer. Steht er nicht in der Liste, was bei Windows häufig ist, tippe seinen Namen oder seine Adresse ein.", "Tippe den Benutzer `stream` und sein Passwort ein.", "Wähle den freigegebenen Ordner, öffne den gewünschten und drücke **{place_use}**. Deine Filme erscheinen gleich.", 2]),
 bad=("Es klappt nicht", [("Der Computer ist nicht erreichbar", "Ist er an und nicht im Ruhezustand? Stell in den Energieeinstellungen ab, dass er am Stromnetz einschläft. Ist der Fernseher im selben Netz und nicht im Gäste-WLAN? Versuch die Adresse statt des Namens: `ipconfig` in Windows, `hostname -I` in Linux."),
  ("Unter Windows immer noch nichts", "Das Netzwerk muss privat sein. Hast du einen anderen Virenschutz oder eine andere Firewall, erlaube dort die Dateifreigabe im Heimnetz."),
  ("Die Anmeldung wird abgelehnt", "Nimm den Benutzer `stream`, nicht deinen eigenen, und achte auf Großbuchstaben. Die Windows-PIN ist kein Passwort. Ein neues setzt du mit `net user stream *` in Windows, `sudo smbpasswd stream` in Linux."),
  ("„SMB 1“ erscheint", "Der Computer bietet nur eine alte Art der Freigabe an, die nicht sicher ist. Schalte in seinen Einstellungen SMB 2 oder 3 ein."),
  ("Es stockt oder bleibt stehen", "Große Filme brauchen gutes WLAN. Am meisten hilft ein Kabel zum Computer oder zum Fernseher.")]),
 safe=("Es bleibt zu Hause", "Öffne in deinem Router nie den Port 445 ins Internet. Stream braucht das nicht. Es liest nur: Es kann deine Dateien weder ändern noch löschen, und der angelegte Benutzer kann nur diesen Ordner lesen.")),
"zh": dict(title="在 Stream 中看你自己的影片", desc="如何从 Windows、Linux、Mac 或 NAS 共享影片文件夹，并在电视或手机上的 Stream 中播放。",
 lead="影片仍留在你的电脑上。你在家庭网络中共享它们所在的文件夹，Stream 就能在电视或手机上播放。大约五分钟，只需设置一次。",
 win=("Windows 10 和 11", ["右键点击“开始”按钮，打开**终端(管理员)**，或以管理员身份打开 PowerShell。下面这行会创建一个仅供 Stream 使用的用户，并要求设置密码。输入时屏幕上不会显示：", USER,
  "右键点击影片文件夹：**属性 > 共享 > 共享…**，输入 `stream`，点击**添加**，保持旁边为**读取**，然后点击**共享**。", None,
  "打开**设置 > 网络和 Internet**，进入当前网络的属性，选择**专用网络**。在公用网络中，Windows 会隐藏该文件夹。",
  "在**设置 > 系统 > 系统信息**中记下电脑名称，然后转到电视。"]),
 pic=("网络访问", "名称", "权限级别", "你", "所有者", "读取", "共享"),
 lin=("Linux", ["适用于 Ubuntu 或 Debian。以下命令安装 Samba，并创建一个仅供 Stream 使用的用户。最后一行会要求设置密码：", LINUX, "打开 Samba 的设置：", CONF,
  "在末尾加入以下内容，换成你自己的文件夹，并把 `anna` 换成你的用户名。按 Ctrl+O、回车、Ctrl+X 保存：", SHARE, "重新启动：", START,
  "仅在使用 ufw 防火墙时需要。如果你的地址不以 192.168 开头，请修改这一部分：", WALL, "第一个数字就是电脑的地址。记下它，然后转到电视：", ADDRESS]),
 mac=("Mac 或 NAS", ["**Mac：**在“系统设置 > 用户与群组”中，添加一个“仅限共享”类型的用户。在“通用 > 共享”中打开文件共享，点按旁边的 ⓘ，添加你的文件夹，并将该用户设为“只读”。在“选项”中，为该用户打开 Windows 文件共享。",
  "**NAS：**在其设置页面中新建一个用户，授予它对共享文件夹的只读权限，并确认已启用 SMB 2 或更高版本。"]),
 app=("在 Stream 中", ["选择**{add_profile} > {my_files}**，然后选择**{place_server}**。", 1, "选择你的电脑。如果列表中没有（Windows 上很常见），请输入它的名称或地址。", "输入用户 `stream` 及其密码。", "选择共享文件夹，打开你想要的文件夹，然后按**{place_use}**。影片很快就会出现。", 2]),
 bad=("无法使用", [("连接不到电脑", "电脑是否已开机且未休眠？请在电源设置中关闭接通电源时的睡眠。电视是否在同一网络，而不是访客 Wi-Fi？试试用地址代替名称：Windows 用 `ipconfig`，Linux 用 `hostname -I`。"),
  ("Windows 上仍然不行", "网络必须是专用网络。如果装有其他杀毒软件或防火墙，请在其中允许家庭网络的文件共享。"),
  ("登录信息不被接受", "请使用用户 `stream`，而不是你自己的用户，并注意大小写。Windows 的 PIN 不是密码。设置新密码：Windows 用 `net user stream *`，Linux 用 `sudo smbpasswd stream`。"),
  ("显示“SMB 1”", "电脑只提供一种不安全的旧式共享方式。请在其设置中启用 SMB 2 或 3。"),
  ("播放中断或卡顿", "大文件需要良好的 Wi-Fi。最有效的办法是用网线连接电脑或电视。")]),
 safe=("只留在家里", "切勿在路由器上向互联网开放 445 端口，Stream 不需要它。Stream 只读取文件，无法更改或删除；你创建的用户也只能读取那个文件夹。")),
}

def words(t):
    t = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    return re.sub(r"`([^`]+)`", r"<code>\1</code>", re.sub(r"\*\*(.+?)\*\*", r"<b>\1</b>", t))

def guide(l, app):
    w = SERVER[l]; title, name, level, you, owner, read, share = w["pic"]
    window = f'<div class=win aria-hidden=true><p>{title}</p><table><tr><th>{name}<th>{level}<tr><td>anna ({you})<td>{owner}<tr class=on><td>stream<td>{read} ▾</table><span>{share}</span></div>'
    def steps(h, items, id):
        out, open_ = [f"<h2 id={id}>{h}</h2>\n<ol>"], False
        for x in items:
            if isinstance(x, str): out.append(("</li>\n" if open_ else "") + "<li>" + words(x.format(**app))); open_ = True
            # One box for each command: pasted together, the question for a password would swallow the next.
            elif isinstance(x, list): out += ["<pre>" + words(y) + "</pre>" for y in (["\n".join(x)] if x is SHARE else x)]
            elif x is None: out.append(window)
            else: out.append(f'<img src="/site/server{x}.webp" width=1280 height=720 loading=lazy alt="">')
        return "\n".join(out) + "</li>\n</ol>"
    jump = " ".join(f"<a href=#{i}>{w[i][0]}</a>" for i in ("win", "lin", "mac", "app", "bad"))
    return (f"<main class='legal guide'>\n<h1>{w['title']}</h1>\n<p>{w['lead']}</p>\n<p class=jump>{jump}</p>\n" + steps(*w["win"], "win") + "\n" + steps(*w["lin"], "lin")
        + f"\n<h2 id=mac>{w['mac'][0]}</h2>\n" + "\n".join(f"<p>{words(x)}</p>" for x in w["mac"][1]) + "\n" + steps(*w["app"], "app")
        + f"\n<h2 id=bad>{w['bad'][0]}</h2>\n<dl>" + "".join(f"<dt>{words(a)}<dd>{words(b)}" for a, b in w["bad"][1]) + f"</dl>\n<h2>{w['safe'][0]}</h2>\n<p>{words(w['safe'][1])}</p>\n</main>")

for l, w in SERVER.items():
    assert w.keys() == SERVER["en"].keys() and all(len(w[k][1]) == len(SERVER["en"][k][1]) for k in ("win", "lin", "mac", "app", "bad")) and len(w["pic"]) == 7, l
