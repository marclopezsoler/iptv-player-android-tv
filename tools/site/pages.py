"""The small pages, each at one address per language: /legal/ and /es/legal/, /stats/ and /es/stats/, /server/ and /es/server/, /install/fire-tv/ and the like. build.py calls write_pages()."""
import json, os, re
from server import SERVER, guide
from devices import DEVICES, KINDS, device, head

HERE = os.path.dirname(os.path.abspath(__file__))
ISSUES = "https://github.com/marclopezsoler/iptv-player-android-tv/issues"
LISTS = '<a href="https://github.com/LaQuay/TDTChannels">TDTChannels</a>, <a href="https://github.com/Free-TV/IPTV">Free-TV</a>, <a href="https://www.radio-browser.info">Radio Browser</a>'

# Legal note: title, then (heading, text) pairs. {l} is the three lists, {i} the link to write to us, whose words come last.
LEGAL = {
"en": ("Legal note", [
 ("Stream is a player", "It comes with no channels, films or series. It hosts none, sells none and gives out no accounts or subscriptions."),
 ("Not for piracy", "Please do not use Stream with services or lists that show channels, sport, films or series without permission from whoever holds the rights. We do not recommend providers, and we do not help with such services."),
 ("What you add is up to you", "Only add services and lists you have the right to watch. That depends on the service and on the law where you live."),
 ("Free channels", "If you choose them, the app loads public lists kept by others: {l}. We do not control them and have not checked the rights of every channel."),
 ("Is something yours?", "If a channel of yours should not be there, ask the list it comes from: that removes it at the source. You can also {i}, and we will look into leaving it out of Stream. Messages there are public, so leave out private details."),
 ("Names and logos", "They belong to their owners. Stream is not affiliated with any broadcaster, IPTV provider or Google."),
 ("No warranty", "Stream is free software under the GPL-3.0 licence and comes without warranty, as far as the law allows.")], "write to us on GitHub"),
"es": ("Aviso legal", [
 ("Stream es un reproductor", "No trae canales, películas ni series. No los aloja, no los vende y no da cuentas ni suscripciones."),
 ("No es para piratear", "No uses Stream con servicios o listas que emitan canales, deportes, películas o series sin permiso de quien tiene los derechos. No recomendamos proveedores ni ayudamos con esos servicios."),
 ("Lo que añades depende de ti", "Añade solo servicios y listas que tengas derecho a ver. Eso depende del servicio y de la ley del lugar donde vives."),
 ("Canales gratuitos", "Si los eliges, la app carga listas públicas que mantienen otros: {l}. No las controlamos y no hemos comprobado los derechos de cada canal."),
 ("¿Hay algo tuyo?", "Si un canal tuyo no debería estar, pídelo a la lista de la que viene: así se retira en el origen. También puedes {i}, y estudiaremos dejarlo fuera de Stream. Los mensajes allí son públicos: no incluyas datos privados."),
 ("Nombres y logotipos", "Son de sus propietarios. Stream no tiene relación con ninguna cadena, proveedor IPTV ni Google."),
 ("Sin garantía", "Stream es software libre con licencia GPL-3.0 y se ofrece sin garantía, hasta donde permita la ley.")], "escribirnos en GitHub"),
"ca": ("Avís legal", [
 ("Stream és un reproductor", "No porta canals, pel·lícules ni sèries. No n'allotja, no en ven i no dona comptes ni subscripcions."),
 ("No és per piratejar", "No facis servir Stream amb serveis o llistes que emetin canals, esports, pel·lícules o sèries sense permís de qui en té els drets. No recomanem proveïdors ni ajudem amb aquests serveis."),
 ("El que hi afegeixes depèn de tu", "Afegeix només serveis i llistes que tinguis dret a veure. Això depèn del servei i de la llei del lloc on vius."),
 ("Canals gratuïts", "Si els tries, l'app carrega llistes públiques que mantenen altres: {l}. No les controlem i no hem comprovat els drets de cada canal."),
 ("Hi ha res teu?", "Si un canal teu no hi hauria de ser, demana-ho a la llista d'on ve: així es retira a l'origen. També pots {i}, i estudiarem deixar-lo fora de Stream. Els missatges allà són públics: no hi posis dades privades."),
 ("Noms i logotips", "Són dels seus propietaris. Stream no té relació amb cap cadena, proveïdor IPTV ni Google."),
 ("Sense garantia", "Stream és programari lliure amb llicència GPL-3.0 i s'ofereix sense garantia, fins on permeti la llei.")], "escriure'ns a GitHub"),
"fr": ("Mentions légales", [
 ("Stream est un lecteur", "Il ne contient ni chaînes, ni films, ni séries. Il n'en héberge pas, n'en vend pas et ne fournit ni comptes ni abonnements."),
 ("Pas pour le piratage", "N'utilisez pas Stream avec des services ou des listes qui diffusent des chaînes, du sport, des films ou des séries sans l'autorisation des ayants droit. Nous ne recommandons aucun fournisseur et n'aidons pas pour ces services."),
 ("Ce que vous ajoutez dépend de vous", "N'ajoutez que des services et des listes que vous avez le droit de regarder. Cela dépend du service et de la loi de votre pays."),
 ("Chaînes gratuites", "Si vous les choisissez, l'app charge des listes publiques tenues par d'autres : {l}. Nous ne les contrôlons pas et n'avons pas vérifié les droits de chaque chaîne."),
 ("Quelque chose vous appartient ?", "Si l'une de vos chaînes ne devrait pas y figurer, adressez-vous à la liste d'où elle vient : elle sera ainsi retirée à la source. Vous pouvez aussi {i}, et nous étudierons son retrait de Stream. Les messages y sont publics : n'y mettez pas de données privées."),
 ("Noms et logos", "Ils appartiennent à leurs propriétaires. Stream n'est lié à aucun diffuseur, fournisseur IPTV ni à Google."),
 ("Sans garantie", "Stream est un logiciel libre sous licence GPL-3.0, fourni sans garantie, dans les limites permises par la loi.")], "nous écrire sur GitHub"),
"it": ("Note legali", [
 ("Stream è un lettore", "Non contiene canali, film o serie. Non ne ospita, non ne vende e non fornisce account o abbonamenti."),
 ("Non è per la pirateria", "Non usare Stream con servizi o liste che trasmettono canali, sport, film o serie senza il permesso di chi ne ha i diritti. Non consigliamo fornitori e non diamo aiuto per questi servizi."),
 ("Quello che aggiungi dipende da te", "Aggiungi solo servizi e liste che hai il diritto di guardare. Dipende dal servizio e dalla legge del luogo in cui vivi."),
 ("Canali gratuiti", "Se li scegli, l'app carica liste pubbliche gestite da altri: {l}. Non le controlliamo e non abbiamo verificato i diritti di ogni canale."),
 ("C'è qualcosa di tuo?", "Se un tuo canale non dovrebbe esserci, chiedi alla lista da cui proviene: così viene tolto all'origine. Puoi anche {i}, e valuteremo di escluderlo da Stream. I messaggi lì sono pubblici: non inserire dati privati."),
 ("Nomi e loghi", "Appartengono ai rispettivi proprietari. Stream non ha legami con emittenti, fornitori IPTV o Google."),
 ("Nessuna garanzia", "Stream è software libero con licenza GPL-3.0, fornito senza garanzia, nei limiti consentiti dalla legge.")], "scriverci su GitHub"),
"de": ("Rechtlicher Hinweis", [
 ("Stream ist ein Player", "Er enthält keine Sender, Filme oder Serien. Er stellt keine bereit, verkauft keine und vergibt keine Konten oder Abos."),
 ("Nicht für Piraterie", "Nutze Stream nicht mit Diensten oder Listen, die Sender, Sport, Filme oder Serien ohne Erlaubnis der Rechteinhaber zeigen. Wir empfehlen keine Anbieter und helfen nicht bei solchen Diensten."),
 ("Was du hinzufügst, liegt bei dir", "Füge nur Dienste und Listen hinzu, die du ansehen darfst. Das hängt vom Dienst und vom Recht an deinem Wohnort ab."),
 ("Freie Sender", "Wenn du sie auswählst, lädt die App öffentliche Listen, die andere pflegen: {l}. Wir kontrollieren sie nicht und haben nicht die Rechte jedes Senders geprüft."),
 ("Gehört dir etwas davon?", "Wenn dein Sender dort nicht stehen sollte, wende dich an die Liste, aus der er stammt: So wird er an der Quelle entfernt. Du kannst auch {i}, und wir prüfen, ob wir ihn aus Stream herausnehmen. Nachrichten dort sind öffentlich: Schreib keine privaten Daten hinein."),
 ("Namen und Logos", "Sie gehören ihren Inhabern. Stream steht in keiner Verbindung zu Sendern, IPTV-Anbietern oder Google."),
 ("Keine Gewährleistung", "Stream ist freie Software unter der GPL-3.0 und wird ohne Gewährleistung angeboten, soweit gesetzlich zulässig.")], "uns auf GitHub schreiben"),
"zh": ("法律声明", [
 ("Stream 是播放器", "它不附带任何频道、电影或剧集，不托管、不出售这些内容，也不提供任何账号或订阅。"),
 ("请勿用于盗版", "请勿将 Stream 用于未经权利人许可而播放频道、体育赛事、电影或剧集的服务或列表。我们不推荐任何服务商，也不为此类服务提供帮助。"),
 ("添加什么由你决定", "请只添加你有权观看的服务和列表。这取决于该服务以及你所在地的法律。"),
 ("免费频道", "如果你选择免费频道，应用会加载由他人维护的公开列表：{l}。我们不控制这些列表，也没有逐一核实每个频道的版权。"),
 ("其中有你的内容吗？", "如果你的频道不应出现在其中，请联系它所在的列表，从源头移除。你也可以{i}，我们会考虑将其从 Stream 中排除。那里的留言是公开的，请勿填写私人信息。"),
 ("名称和标志", "均归其所有者所有。Stream 与任何电视台、IPTV 服务商或 Google 均无关联。"),
 ("无担保", "Stream 是采用 GPL-3.0 许可证的自由软件，在法律允许的范围内不提供任何担保。")], "在 GitHub 上联系我们"),
}
# Change it whenever the words above change.
DATED = {"en": "Last changed on 29 December 2026", "es": "Último cambio: 29 de diciembre de 2026", "ca": "Últim canvi: 29 de desembre de 2026", "fr": "Dernière modification : 29 décembre 2026", "it": "Ultima modifica: 29 dicembre 2026", "de": "Zuletzt geändert am 29. Dezember 2026", "zh": "最后更新：2026年12月29日"}
assert all(len(p) == 7 for _, p, _ in LEGAL.values())

STATS = {
 "en": {"h": "Downloads in total", "days": "Total, day by day", "by": "By version", "n1": "These are downloads, not people. Updates, repeat downloads, bots and our own checks count too.", "n2": "GitHub counts them. Once a day, and with every release, we save the date, the version and the number, and nothing about who downloaded it.", "csv": "All the numbers", "on": "Updated on", "err": "The numbers could not be loaded."},
 "es": {"h": "Descargas en total", "days": "Total, día a día", "by": "Por versión", "on": "Actualizado el", "n1": "Son descargas, no personas. También cuentan las actualizaciones, las descargas repetidas, los bots y nuestras propias pruebas.", "n2": "Las cuenta GitHub. Una vez al día, y con cada nueva versión, guardamos la fecha, la versión y el número, y nada sobre quién la descargó.", "csv": "Todos los números", "err": "No se han podido cargar los números."},
 "ca": {"h": "Descàrregues en total", "days": "Total, dia a dia", "by": "Per versió", "on": "Actualitzat el", "n1": "Són descàrregues, no persones. També hi compten les actualitzacions, les descàrregues repetides, els bots i les nostres pròpies proves.", "n2": "Les compta GitHub. Un cop al dia, i amb cada versió nova, desem la data, la versió i el número, i res sobre qui l'ha baixada.", "csv": "Tots els números", "err": "No s'han pogut carregar els números."},
 "fr": {"h": "Téléchargements au total", "days": "Total, jour après jour", "by": "Par version", "on": "Mis à jour le", "n1": "Ce sont des téléchargements, pas des personnes. Les mises à jour, les téléchargements répétés, les robots et nos propres vérifications comptent aussi.", "n2": "C'est GitHub qui les compte. Une fois par jour, et à chaque nouvelle version, nous enregistrons la date, la version et le nombre, et rien sur la personne qui télécharge.", "csv": "Tous les chiffres", "err": "Impossible de charger les chiffres."},
 "it": {"h": "Download in totale", "days": "Totale, giorno per giorno", "by": "Per versione", "on": "Aggiornato il", "n1": "Sono download, non persone. Contano anche gli aggiornamenti, i download ripetuti, i bot e le nostre verifiche.", "n2": "Li conta GitHub. Una volta al giorno, e a ogni nuova versione, salviamo la data, la versione e il numero, e nulla su chi l'ha scaricata.", "csv": "Tutti i numeri", "err": "Impossibile caricare i numeri."},
 "de": {"h": "Downloads insgesamt", "days": "Gesamtzahl, Tag für Tag", "by": "Nach Version", "on": "Aktualisiert am", "n1": "Das sind Downloads, keine Personen. Updates, wiederholte Downloads, Bots und unsere eigenen Prüfungen zählen mit.", "n2": "GitHub zählt sie. Einmal am Tag und bei jeder neuen Version speichern wir Datum, Version und Anzahl, und nichts darüber, wer heruntergeladen hat.", "csv": "Alle Zahlen", "err": "Die Zahlen konnten nicht geladen werden."},
 "zh": {"h": "总下载量", "days": "每日总量", "by": "按版本", "on": "更新于", "n1": "这是下载次数，不是人数。更新、重复下载、机器人和我们自己的检查也计算在内。", "n2": "由 GitHub 统计。我们每天以及每次发布新版本时保存日期、版本和次数，不保存任何下载者的信息。", "csv": "全部数据", "err": "无法加载数据。"},
}

def write_pages(names, site, write, app, apk):
    """Returns the paths written, for the sitemap."""
    shell = open(os.path.join(HERE, "small.html"), encoding="utf-8").read(); chart = open(os.path.join(HERE, "stats.html"), encoding="utf-8").read()
    assert LEGAL.keys() == STATS.keys() == SERVER.keys() == DEVICES.keys() == names.keys()
    fill = lambda s, v: re.sub(r"\{\{(\w+)\}\}", lambda m: v[m.group(1)], s)
    code = lambda l: "zh-Hans" if l == "zh" else l
    pages = ["legal", "stats", "server"] + [f"install/{k}" for k in KINDS]
    for page in pages:
        path = lambda l: f"/{page}/" if l == "en" else f"/{l}/{page}/"
        for l in names:
            if page == "legal":
                title, parts, words = LEGAL[l]; desc = parts[0][1]
                body = f"<main class=legal>\n<h1>{title}</h1>\n" + "\n".join(f"<h2>{h}</h2>\n<p>{t.format(l=LISTS, i=f'<a href={chr(34)}{ISSUES}{chr(34)}>{words}</a>')}</p>" for h, t in parts) + f"\n<p>{DATED[l]}</p>\n</main>"
            elif page == "server": title, desc, body = SERVER[l]["title"], SERVER[l]["desc"], guide(l, app(l))
            elif page.startswith("install/"): kind = page.split("/")[1]; (title, desc), body = head(l, kind), device(l, kind, app(l), apk, ISSUES)
            else:
                w = STATS[l]; title, desc = w["h"], w["n2"]; body = fill(chart, {**w, "words": json.dumps({"on": w["on"], "err": w["err"]}, ensure_ascii=False)})
            write(path(l).strip("/") + "/index.html", fill(shell, {
                "lang": code(l), "code_": l, "page": page, "title": title, "desc": desc, "body": body, "home": "/" if l == "en" else f"/{l}/", "url": site + path(l), "langs": json.dumps(list(names)),
                "connect": " connect-src 'self';" if page == "stats" else "",
                "alternates": "\n".join(f'<link rel="alternate" hreflang="{code(x)}" href="{site}{path(x)}">' for x in names) + f'\n<link rel="alternate" hreflang="x-default" href="{site}{path("en")}">',
                "languages": " ".join(f'<a href="{path(x)}" lang="{code(x)}" hreflang="{code(x)}" data-lang="{x}"{" aria-current=page" if x == l else ""}>{names[x]}</a>' for x in names)}))
    return pages
