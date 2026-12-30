"""How to install Stream, one page for each kind of device: /install/fire-tv/ and /es/install/fire-tv/. The steps every TV shares come from texts.py.
Only the Chromecast has been tried by us; the menus of the others are from their makers' help and may be named differently. **bold** as in Markdown."""
import re
from texts import T

KINDS = ["fire-tv", "google-tv", "android-tv", "tv-box", "phone"]
FIRE = "Fire TV Stick 4K Select (2025), Fire TV Stick HD (2026), Fire TV Stick 4K (2026)"
SITE = "stream.marclopez.xyz"

# names: as in KINDS. check: the same, what to look at first. fire: the steps only a Fire TV needs. path: where the permission is, for Google TV and for Android TV.
DEVICES = {
"en": dict(title="Stream on {d}", desc="How to install Stream on {d}, step by step and without a computer.",
 names=["Fire TV Stick", "Chromecast and Google TV", "TVs with Android TV", "TV boxes", "Android phone or tablet"],
 lead="It takes about five minutes, and you do not need a computer.", untested="We have not tried Stream on this kind of device yet. If something does not work, please {i}.", write="tell us",
 h=("Check your device", "Install", "Updates", "If it does not work", "Other devices"),
 check=["Open **Settings > My Fire TV > About**. You need **Fire OS 7 or later**. Fire OS 5 and 6 are too old. If it only says “OS”, with a version that starts with 1, it runs Vega OS, which cannot install Android apps: {v}.",
  "This is for the Chromecast with Google TV, the Google TV Streamer and TVs with Google TV. Older Chromecasts, without a remote, have no apps of their own.",
  "Many TVs by Sony, Philips, TCL, Hisense or Xiaomi have it. You need Google Play and **Android 9 or later**: look in **Settings > Device Preferences > About**. TVs by Samsung and LG use other systems and cannot run Stream; a stick or a box plugged into them can.",
  "Such as the Nvidia Shield, the Xiaomi TV Box or the onn boxes. You need Google Play and **Android 9 or later**: look in **Settings > Device Preferences > About**.",
  "You need **Android 9 or later**: look in **Settings > About phone**."],
 fire=["Install **Downloader** from the Amazon Appstore.", "In **Settings > My Fire TV > About**, press OK seven times on the name of your device. That shows the developer options.", "Go back once, open **Developer options > Install unknown apps** and turn on Downloader."],
 allow="If a settings screen opens, turn on Downloader, press Back and choose Install again.", update="In Stream, open **{settings} > {check_updates}**. What you have set up stays.",
 path=("Android does not ask for permission", "Turn it on yourself in **{p}**, for Downloader."), paths=("Settings > Apps > Security & restrictions > Unknown sources", "Settings > Device Preferences > Security & restrictions > Unknown sources"),
 bug=("Downloader is not in the list", "In 2026 a fault in Fire OS hid it on many devices. Install the updates in **Settings > My Fire TV > About**, restart the device and look again."),
 addr=("The address does not open", "Type it exactly, with **/tv** at the end."), old=("It says the app was not installed", "The system may be too old, or there may be too little free space."),
 warn=("You see a warning about unknown apps", "It appears for every app from outside the store. Stream's code is public, and the checksum of each version is on the home page."),
 sam=("A Samsung blocks it", "Turn off **Auto Blocker** in **Settings > Security and privacy** while you install, then turn it on again."), late=("Reminders come late or not at all", "Allow notifications and exact alarms, and set Stream's battery use to “Unrestricted” in its app settings.")),
"es": dict(title="Stream en {d}", desc="Cómo instalar Stream en {d}, paso a paso y sin ordenador.",
 names=["Fire TV Stick", "Chromecast y Google TV", "Teles con Android TV", "TV box", "Móvil o tableta Android"],
 lead="Son unos cinco minutos y no hace falta ordenador.", untested="Aún no hemos probado Stream en este tipo de dispositivo. Si algo no funciona, {i}.", write="cuéntanoslo",
 h=("Comprueba tu dispositivo", "Instalar", "Actualizaciones", "Si no funciona", "Otros dispositivos"),
 check=["Abre **Configuración > Mi Fire TV > Acerca de**. Necesitas **Fire OS 7 o posterior**. Fire OS 5 y 6 son demasiado antiguos. Si solo pone «OS», con una versión que empieza por 1, lleva Vega OS, que no puede instalar apps de Android: {v}.",
  "Vale para el Chromecast con Google TV, el Google TV Streamer y las teles con Google TV. Los Chromecast antiguos, sin mando, no tienen apps propias.",
  "Lo llevan muchas teles de Sony, Philips, TCL, Hisense o Xiaomi. Necesitas Google Play y **Android 9 o posterior**: míralo en **Ajustes > Preferencias del dispositivo > Información**. Las teles Samsung y LG usan otros sistemas y no pueden con Stream; un stick o una TV box conectados a ellas, sí.",
  "Como la Nvidia Shield, la Xiaomi TV Box o las onn. Necesitas Google Play y **Android 9 o posterior**: míralo en **Ajustes > Preferencias del dispositivo > Información**.",
  "Necesitas **Android 9 o posterior**: míralo en **Ajustes > Información del teléfono**."],
 fire=["Instala **Downloader** desde la Appstore de Amazon.", "En **Configuración > Mi Fire TV > Acerca de**, pulsa OK siete veces sobre el nombre del dispositivo. Así aparecen las opciones para desarrolladores.", "Vuelve atrás una vez, abre **Opciones para desarrolladores > Instalar apps desconocidas** y activa Downloader."],
 allow="Si se abre una pantalla de ajustes, activa Downloader, pulsa Atrás y elige Instalar otra vez.", update="En Stream, abre **{settings} > {check_updates}**. Lo que has configurado se conserva.",
 path=("Android no pide permiso", "Actívalo tú en **{p}**, para Downloader."), paths=("Ajustes > Aplicaciones > Seguridad y restricciones > Fuentes desconocidas", "Ajustes > Preferencias del dispositivo > Seguridad y restricciones > Fuentes desconocidas"),
 bug=("Downloader no sale en la lista", "En 2026 un fallo de Fire OS lo ocultó en muchos dispositivos. Instala las actualizaciones en **Configuración > Mi Fire TV > Acerca de**, reinicia el dispositivo y mira otra vez."),
 addr=("La dirección no se abre", "Escríbela tal cual, con **/tv** al final."), old=("Dice que la app no se ha instalado", "Puede que el sistema sea demasiado antiguo o que falte espacio libre."),
 warn=("Sale un aviso sobre apps desconocidas", "Aparece con cualquier app de fuera de la tienda. El código de Stream es público, y la suma de comprobación de cada versión está en la página de inicio."),
 sam=("Un Samsung lo bloquea", "Desactiva el **Bloqueador automático** en **Ajustes > Seguridad y privacidad** mientras instalas y luego vuelve a activarlo."), late=("Los recordatorios llegan tarde o no llegan", "Permite las notificaciones y las alarmas exactas, y pon la batería de Stream en «Sin restricciones» en los ajustes de la app.")),
"ca": dict(title="Stream a {d}", desc="Com instal·lar Stream a {d}, pas a pas i sense ordinador.",
 names=["Fire TV Stick", "Chromecast i Google TV", "Teles amb Android TV", "TV box", "Mòbil o tauleta Android"],
 lead="Són uns cinc minuts i no cal ordinador.", untested="Encara no hem provat Stream en aquest tipus de dispositiu. Si alguna cosa no funciona, {i}.", write="explica'ns-ho",
 h=("Comprova el teu dispositiu", "Instal·lar", "Actualitzacions", "Si no funciona", "Altres dispositius"),
 check=["Obre **Configuración > Mi Fire TV > Acerca de**. Necessites **Fire OS 7 o posterior**. Fire OS 5 i 6 són massa antics. Si només hi posa «OS», amb una versió que comença per 1, porta Vega OS, que no pot instal·lar aplicacions d'Android: {v}.",
  "Val per al Chromecast amb Google TV, el Google TV Streamer i les teles amb Google TV. Els Chromecast antics, sense comandament, no tenen aplicacions pròpies.",
  "El porten moltes teles de Sony, Philips, TCL, Hisense o Xiaomi. Necessites Google Play i **Android 9 o posterior**: mira-ho a **Configuració > Preferències del dispositiu > Informació**. Les teles Samsung i LG fan servir altres sistemes i no poden amb Stream; un stick o una TV box connectats a la tele, sí.",
  "Com la Nvidia Shield, la Xiaomi TV Box o les onn. Necessites Google Play i **Android 9 o posterior**: mira-ho a **Configuració > Preferències del dispositiu > Informació**.",
  "Necessites **Android 9 o posterior**: mira-ho a **Configuració > Informació del telèfon**."],
 fire=["Instal·la **Downloader** des de l'Appstore d'Amazon.", "A **Configuración > Mi Fire TV > Acerca de**, prem OK set vegades sobre el nom del dispositiu. Així apareixen les opcions per a desenvolupadors.", "Torna enrere un cop, obre **Opciones para desarrolladores > Instalar apps desconocidas** i activa Downloader."],
 allow="Si s'obre una pantalla de configuració, activa Downloader, prem Enrere i tria Instal·la un altre cop.", update="A Stream, obre **{settings} > {check_updates}**. El que has configurat es conserva.",
 path=("Android no demana permís", "Activa'l tu a **{p}**, per a Downloader."), paths=("Configuració > Aplicacions > Seguretat i restriccions > Fonts desconegudes", "Configuració > Preferències del dispositiu > Seguretat i restriccions > Fonts desconegudes"),
 bug=("Downloader no surt a la llista", "El 2026 una errada de Fire OS el va amagar en molts dispositius. Instal·la les actualitzacions a **Configuración > Mi Fire TV > Acerca de**, reinicia el dispositiu i torna-ho a mirar."),
 addr=("L'adreça no s'obre", "Escriu-la tal com és, amb **/tv** al final."), old=("Diu que l'aplicació no s'ha instal·lat", "Potser el sistema és massa antic o falta espai lliure."),
 warn=("Surt un avís sobre aplicacions desconegudes", "Apareix amb qualsevol aplicació de fora de la botiga. El codi de Stream és públic, i la suma de comprovació de cada versió és a la pàgina d'inici."),
 sam=("Un Samsung ho bloqueja", "Desactiva el **Bloquejador automàtic** a **Configuració > Seguretat i privacitat** mentre instal·les i després torna'l a activar."), late=("Els recordatoris arriben tard o no arriben", "Permet les notificacions i les alarmes exactes, i posa la bateria de Stream en «Sense restriccions» a la configuració de l'aplicació.")),
"fr": dict(title="Stream sur {d}", desc="Comment installer Stream sur {d}, pas à pas et sans ordinateur.",
 names=["Fire TV Stick", "Chromecast et Google TV", "Téléviseurs Android TV", "Box TV Android", "Téléphone ou tablette Android"],
 lead="Cela prend environ cinq minutes, sans ordinateur.", untested="Nous n'avons pas encore essayé Stream sur ce type d'appareil. Si quelque chose ne marche pas, {i}.", write="dites-le-nous",
 h=("Vérifiez votre appareil", "Installer", "Mises à jour", "Si ça ne marche pas", "Autres appareils"),
 check=["Ouvrez **Paramètres > Ma Fire TV > À propos**. Il faut **Fire OS 7 ou plus récent**. Fire OS 5 et 6 sont trop anciens. S'il n'y a que « OS », avec une version qui commence par 1, l'appareil utilise Vega OS, qui ne peut pas installer d'applis Android : {v}.",
  "Pour le Chromecast avec Google TV, le Google TV Streamer et les téléviseurs avec Google TV. Les anciens Chromecast, sans télécommande, n'ont pas d'applis.",
  "Beaucoup de téléviseurs Sony, Philips, TCL, Hisense ou Xiaomi l'ont. Il faut Google Play et **Android 9 ou plus récent** : regardez dans **Paramètres > Préférences relatives à l'appareil > À propos**. Les téléviseurs Samsung et LG ont d'autres systèmes et ne peuvent pas utiliser Stream ; une clé ou une box branchée dessus, oui.",
  "Comme la Nvidia Shield, la Xiaomi TV Box ou les onn. Il faut Google Play et **Android 9 ou plus récent** : regardez dans **Paramètres > Préférences relatives à l'appareil > À propos**.",
  "Il faut **Android 9 ou plus récent** : regardez dans **Paramètres > À propos du téléphone**."],
 fire=["Installez **Downloader** depuis l'Appstore d'Amazon.", "Dans **Paramètres > Ma Fire TV > À propos**, appuyez sept fois sur OK sur le nom de l'appareil. Les options pour les développeurs apparaissent.", "Revenez une fois en arrière, ouvrez **Options pour les développeurs > Installer des applis inconnues** et activez Downloader."],
 allow="Si un écran de réglages s'ouvre, activez Downloader, appuyez sur Retour et choisissez de nouveau Installer.", update="Dans Stream, ouvrez **{settings} > {check_updates}**. Vos réglages sont conservés.",
 path=("Android ne demande pas l'autorisation", "Activez-la vous-même dans **{p}**, pour Downloader."), paths=("Paramètres > Applications > Sécurité et restrictions > Sources inconnues", "Paramètres > Préférences relatives à l'appareil > Sécurité et restrictions > Sources inconnues"),
 bug=("Downloader n'est pas dans la liste", "En 2026, un défaut de Fire OS l'a masqué sur beaucoup d'appareils. Installez les mises à jour dans **Paramètres > Ma Fire TV > À propos**, redémarrez l'appareil et regardez de nouveau."),
 addr=("L'adresse ne s'ouvre pas", "Tapez-la exactement, avec **/tv** à la fin."), old=("L'appli n'a pas été installée", "Le système est peut-être trop ancien, ou il manque de l'espace libre."),
 warn=("Un avertissement parle d'applis inconnues", "Il apparaît pour toute appli qui ne vient pas de la boutique. Le code de Stream est public, et la somme de contrôle de chaque version est sur la page d'accueil."),
 sam=("Un Samsung le bloque", "Désactivez le **Bloqueur automatique** dans **Paramètres > Sécurité et confidentialité** pendant l'installation, puis réactivez-le."), late=("Les rappels arrivent tard ou pas du tout", "Autorisez les notifications et les alarmes exactes, et réglez la batterie de Stream sur « Non restreinte » dans les paramètres de l'appli.")),
"it": dict(title="Stream su {d}", desc="Come installare Stream su {d}, passo dopo passo e senza computer.",
 names=["Fire TV Stick", "Chromecast e Google TV", "TV con Android TV", "TV box", "Telefono o tablet Android"],
 lead="Bastano circa cinque minuti e non serve un computer.", untested="Non abbiamo ancora provato Stream su questo tipo di dispositivo. Se qualcosa non funziona, {i}.", write="scrivici",
 h=("Controlla il dispositivo", "Installare", "Aggiornamenti", "Se non funziona", "Altri dispositivi"),
 check=["Apri **Impostazioni > La mia Fire TV > Informazioni**. Serve **Fire OS 7 o successivo**. Fire OS 5 e 6 sono troppo vecchi. Se c'è scritto solo «OS», con una versione che inizia per 1, usa Vega OS, che non può installare app Android: {v}.",
  "Vale per Chromecast con Google TV, Google TV Streamer e le TV con Google TV. I vecchi Chromecast, senza telecomando, non hanno app proprie.",
  "Lo hanno molte TV Sony, Philips, TCL, Hisense o Xiaomi. Servono Google Play e **Android 9 o successivo**: guarda in **Impostazioni > Preferenze dispositivo > Informazioni**. Le TV Samsung e LG usano altri sistemi e non possono usare Stream; una chiavetta o un box collegati alla TV sì.",
  "Come Nvidia Shield, Xiaomi TV Box o i box onn. Servono Google Play e **Android 9 o successivo**: guarda in **Impostazioni > Preferenze dispositivo > Informazioni**.",
  "Serve **Android 9 o successivo**: guarda in **Impostazioni > Informazioni sul telefono**."],
 fire=["Installa **Downloader** dall'Appstore di Amazon.", "In **Impostazioni > La mia Fire TV > Informazioni**, premi OK sette volte sul nome del dispositivo. Compaiono le opzioni sviluppatore.", "Torna indietro una volta, apri **Opzioni sviluppatore > Installa app sconosciute** e attiva Downloader."],
 allow="Se si apre una schermata di impostazioni, attiva Downloader, premi Indietro e scegli di nuovo Installa.", update="In Stream, apri **{settings} > {check_updates}**. Ciò che hai configurato resta.",
 path=("Android non chiede il permesso", "Attivalo tu in **{p}**, per Downloader."), paths=("Impostazioni > App > Sicurezza e limitazioni > Origini sconosciute", "Impostazioni > Preferenze dispositivo > Sicurezza e limitazioni > Origini sconosciute"),
 bug=("Downloader non è nell'elenco", "Nel 2026 un difetto di Fire OS lo ha nascosto su molti dispositivi. Installa gli aggiornamenti in **Impostazioni > La mia Fire TV > Informazioni**, riavvia il dispositivo e controlla di nuovo."),
 addr=("L'indirizzo non si apre", "Scrivilo esattamente, con **/tv** alla fine."), old=("Dice che l'app non è stata installata", "Il sistema può essere troppo vecchio, oppure manca spazio libero."),
 warn=("Compare un avviso sulle app sconosciute", "Compare per ogni app che non viene dallo store. Il codice di Stream è pubblico, e il checksum di ogni versione è nella pagina iniziale."),
 sam=("Un Samsung lo blocca", "Disattiva il **Blocco automatico** in **Impostazioni > Sicurezza e privacy** durante l'installazione, poi riattivalo."), late=("I promemoria arrivano tardi o non arrivano", "Consenti le notifiche e le sveglie esatte, e imposta la batteria di Stream su «Senza limitazioni» nelle impostazioni dell'app.")),
"de": dict(title="Stream auf {d}", desc="So installierst du Stream auf {d}, Schritt für Schritt und ohne Computer.",
 names=["Fire TV Stick", "Chromecast und Google TV", "Fernseher mit Android TV", "TV-Box", "Android-Handy oder -Tablet"],
 lead="Es dauert etwa fünf Minuten, und du brauchst keinen Computer.", untested="Auf dieser Art von Gerät haben wir Stream noch nicht ausprobiert. Wenn etwas nicht klappt, {i}.", write="sag uns Bescheid",
 h=("Prüfe dein Gerät", "Installieren", "Updates", "Wenn es nicht klappt", "Andere Geräte"),
 check=["Öffne **Einstellungen > Mein Fire TV > Info**. Du brauchst **Fire OS 7 oder neuer**. Fire OS 5 und 6 sind zu alt. Steht dort nur „OS“ mit einer Version, die mit 1 beginnt, läuft Vega OS, das keine Android-Apps installieren kann: {v}.",
  "Das gilt für Chromecast mit Google TV, Google TV Streamer und Fernseher mit Google TV. Ältere Chromecasts ohne Fernbedienung haben keine eigenen Apps.",
  "Viele Fernseher von Sony, Philips, TCL, Hisense oder Xiaomi haben es. Du brauchst Google Play und **Android 9 oder neuer**: Sieh unter **Einstellungen > Geräteeinstellungen > Info** nach. Fernseher von Samsung und LG nutzen andere Systeme und können Stream nicht ausführen, ein angeschlossener Stick oder eine Box schon.",
  "Zum Beispiel Nvidia Shield, Xiaomi TV Box oder die onn-Boxen. Du brauchst Google Play und **Android 9 oder neuer**: Sieh unter **Einstellungen > Geräteeinstellungen > Info** nach.",
  "Du brauchst **Android 9 oder neuer**: Sieh unter **Einstellungen > Über das Telefon** nach."],
 fire=["Installiere **Downloader** aus dem Amazon Appstore.", "Drücke unter **Einstellungen > Mein Fire TV > Info** siebenmal OK auf dem Namen deines Geräts. Dann erscheinen die Entwickleroptionen.", "Geh einmal zurück, öffne **Entwickleroptionen > Unbekannte Apps installieren** und schalte Downloader ein."],
 allow="Öffnet sich eine Einstellungsseite, schalte Downloader ein, drücke Zurück und wähle noch einmal Installieren.", update="Öffne in Stream **{settings} > {check_updates}**. Was du eingerichtet hast, bleibt erhalten.",
 path=("Android fragt nicht nach der Erlaubnis", "Schalte sie selbst ein, unter **{p}**, für Downloader."), paths=("Einstellungen > Apps > Sicherheit & Einschränkungen > Unbekannte Quellen", "Einstellungen > Geräteeinstellungen > Sicherheit & Einschränkungen > Unbekannte Quellen"),
 bug=("Downloader fehlt in der Liste", "2026 hat ein Fehler in Fire OS es auf vielen Geräten ausgeblendet. Installiere die Updates unter **Einstellungen > Mein Fire TV > Info**, starte das Gerät neu und sieh noch einmal nach."),
 addr=("Die Adresse öffnet sich nicht", "Tippe sie genau so ein, mit **/tv** am Ende."), old=("Die App wurde nicht installiert", "Vielleicht ist das System zu alt, oder es fehlt freier Speicher."),
 warn=("Es kommt eine Warnung vor unbekannten Apps", "Sie erscheint bei jeder App, die nicht aus dem Store kommt. Der Code von Stream ist öffentlich, und die Prüfsumme jeder Version steht auf der Startseite."),
 sam=("Ein Samsung blockiert es", "Schalte unter **Einstellungen > Sicherheit und Datenschutz** die **Automatische Sperre** aus, solange du installierst, und danach wieder ein."), late=("Erinnerungen kommen spät oder gar nicht", "Erlaube Benachrichtigungen und exakte Wecker, und stelle den Akkuverbrauch von Stream in den App-Einstellungen auf „Nicht eingeschränkt“.")),
"zh": dict(title="在{d}上安装 Stream", desc="如何在{d}上安装 Stream：分步说明，无需电脑。",
 names=["Fire TV Stick", "Chromecast 和 Google TV", "Android TV 电视", "电视盒子", "安卓手机或平板"],
 lead="大约需要五分钟，无需电脑。", untested="我们尚未在这类设备上试用过 Stream。如果有问题，请{i}。", write="告诉我们",
 h=("检查你的设备", "安装", "更新", "如果无法使用", "其他设备"),
 check=["打开**设置 > 我的 Fire TV > 关于**。需要 **Fire OS 7 或更高版本**，Fire OS 5 和 6 太旧。如果只显示“OS”且版本号以 1 开头，说明它运行的是 Vega OS，无法安装安卓应用：{v}。",
  "适用于带 Google TV 的 Chromecast、Google TV Streamer 以及带 Google TV 的电视。没有遥控器的旧款 Chromecast 不能安装应用。",
  "索尼、飞利浦、TCL、海信、小米的许多电视都采用 Android TV。需要 Google Play 和 **Android 9 或更高版本**：请在**设置 > 设备偏好设置 > 关于**中查看。三星和 LG 电视使用其他系统，无法运行 Stream，但可以外接电视棒或电视盒子。",
  "例如 Nvidia Shield、小米电视盒子国际版或 onn 盒子。需要 Google Play 和 **Android 9 或更高版本**：请在**设置 > 设备偏好设置 > 关于**中查看。",
  "需要 **Android 9 或更高版本**：请在**设置 > 关于手机**中查看。"],
 fire=["从亚马逊应用商店安装 **Downloader**。", "在**设置 > 我的 Fire TV > 关于**中，在设备名称上连按七次确定键，即可显示开发者选项。", "返回一次，打开**开发者选项 > 安装未知应用**，然后开启 Downloader。"],
 allow="如果打开了设置页面，请开启 Downloader，按返回键，再次选择安装。", update="在 Stream 中打开**{settings} > {check_updates}**。你的设置会保留。",
 path=("安卓没有请求许可", "请自行在**{p}**中为 Downloader 开启。"), paths=("设置 > 应用 > 安全和限制 > 未知来源", "设置 > 设备偏好设置 > 安全和限制 > 未知来源"),
 bug=("列表中没有 Downloader", "2026 年，Fire OS 的一个故障使它在许多设备上不显示。请在**设置 > 我的 Fire TV > 关于**中安装更新，重启设备后再查看。"),
 addr=("网址打不开", "请准确输入，末尾要有 **/tv**。"), old=("提示应用未安装", "可能是系统版本太旧，或可用空间不足。"),
 warn=("出现未知应用警告", "任何不是来自应用商店的应用都会出现此提示。Stream 的代码是公开的，每个版本的校验和都在首页上。"),
 sam=("三星手机阻止安装", "安装时请在**设置 > 安全和隐私**中关闭**自动拦截程序**，装好后再重新开启。"), late=("提醒迟到或没有出现", "请允许通知和精确闹钟，并在应用设置中将 Stream 的电池用量设为“不受限制”。")),
}
for l, w in DEVICES.items(): assert w.keys() == DEVICES["en"].keys() and len(w["names"]) == len(w["check"]) == len(KINDS) and len(w["fire"]) == 3 and len(w["h"]) == 5, l

# After the settings of a Fire TV, "open it" would not say what.
OPEN = {"en": "Open Downloader.", "es": "Abre Downloader.", "ca": "Obre Downloader.", "fr": "Ouvrez Downloader.", "it": "Apri Downloader.", "de": "Öffne Downloader.", "zh": "打开 Downloader。"}
bold = lambda s: re.sub(r"\*\*(.+?)\*\*", r"<b>\1</b>", s.replace("&", "&amp;"))
home = lambda l: "/" if l == "en" else f"/{l}/"
def head(l, kind):
    w = DEVICES[l]; d = w["names"][KINDS.index(kind)]
    if d.split()[0] in ("Teles", "Móvil", "Mòbil", "Téléviseurs", "Téléphone", "Telefono"): d = d[0].lower() + d[1:]  # Inside a sentence.
    return w["title"].format(d=d), w["desc"].format(d=d)
def links(l, but=None): return " ".join(f'<a href="{home(l)}install/{k}/">{n}</a>' for k, n in zip(KINDS, DEVICES[l]["names"]) if k != but)

def device(l, kind, app, apk, issues):
    w, t, n = DEVICES[l], T[l], KINDS.index(kind); h = w["h"]
    if kind == "phone": steps = [f'{t["p1"]}<br><a class=btn href="{apk}">{t["dl"]}</a>', t["p2"], t["p3"]]; bad = [w["warn"], w["sam"], w["old"], w["late"]]
    else:
        steps = ([bold(x) for x in w["fire"]] if kind == "fire-tv" else [t["s1"]]) + [t["s2"] if kind != "fire-tv" else OPEN[l] + re.split(r"(?<=[.。])", t["s2"], maxsplit=1)[1], f'{t["s3"]}<pre>{SITE}/tv</pre>', t["s4"] + ("" if kind == "fire-tv" else " " + w["allow"])]
        first = w["bug"] if kind == "fire-tv" else (w["path"][0], w["path"][1].format(p=w["paths"][kind != "google-tv"]))
        bad = [first, w["addr"], w["warn"], w["old"]]
    note = "" if kind in ("google-tv", "phone") else "\n<p>" + w["untested"].format(i=f'<a href="{issues}">{w["write"]}</a>') + "</p>"
    end = f"\n<p>{t['noios']}</p>" if kind == "phone" else ""
    return (f"<main class='legal guide'>\n<h1>{head(l, kind)[0]}</h1>\n<p>{w['lead']}</p>{note}\n<h2>{h[0]}</h2>\n<p>{bold(w['check'][n].format(v=FIRE))}</p>{end}\n<h2>{h[1]}</h2>\n<ol>\n"
        + "\n".join(f"<li>{x}</li>" for x in steps) + f"\n</ol>\n<h2>{h[2]}</h2>\n<p>{bold(w['update'].format(**app))}</p>\n<h2>{h[3]}</h2>\n<dl>" + "".join(f"<dt>{a}<dd>{bold(b)}" for a, b in bad)
        + f"</dl>\n<h2>{h[4]}</h2>\n<p class=jump>{links(l, kind)}</p>\n</main>")
