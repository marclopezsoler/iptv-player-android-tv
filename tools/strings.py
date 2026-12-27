#!/usr/bin/env python3
"""Single table for interface text. Run to regenerate res/values*/strings.xml."""
import os
from xml.sax.saxutils import escape
T = """
home|Home|Inici|Inicio
films|Films|Pel·lícules|Películas
series|Series|Sèries|Series
live|Live|En directe|En directo
search|Search|Cerca|Buscar
settings|Settings|Configuració|Ajustes
continue_watching|Continue watching|Continua mirant|Seguir viendo
favourites|Favourites|Preferits|Favoritos
favourite_channels|Favourite channels|Canals preferits|Canales favoritos
recent_films|Recently added films|Pel·lícules afegides fa poc|Películas añadidas recientemente
recent_series|Recently added series|Sèries afegides fa poc|Series añadidas recientemente
play|Play|Reprodueix|Reproducir
resume|Resume|Continua|Continuar
start_over|Start over|Des del principi|Desde el principio
details|Details|Detalls|Detalles
add_favourite|Add to favourites|Afegeix a preferits|Añadir a favoritos
remove_favourite|Remove from favourites|Treu de preferits|Quitar de favoritos
see_all|See all|Mostra-ho tot|Ver todo
edit_categories|Edit categories|Edita les categories|Editar categorías
edit_hint|OK shows or hides. Left and right move it up or down.|OK mostra o amaga. Esquerra i dreta la mouen amunt o avall.|OK muestra u oculta. Izquierda y derecha la mueven arriba o abajo.
hidden|Hidden|Amagada|Oculta
other|Other|Altres|Otros
sort_added|Recently added|Afegides fa poc|Añadidas recientemente
sort_title|Title|Títol|Título
sort_year|Year|Any|Año
sort_rating|Rating|Puntuació|Puntuación
season|Season %d|Temporada %d|Temporada %d
episode|Episode %d|Episodi %d|Episodio %d
cast|Cast|Repartiment|Reparto
director|Director|Direcció|Dirección
search_hint|Films, series and channels|Pel·lícules, sèries i canals|Películas, series y canales
no_results|Nothing found|No s\\'ha trobat res|No se ha encontrado nada
channels|Channels|Canals|Canales
guide|Guide|Guia|Guía
now|Now|Ara|Ahora
next|Next|Després|Después
no_guide|No guide information|Sense informació de guia|Sin información de guía
catch_up|Past programmes|Programes anteriors|Programas anteriores
watch|Watch|Mira|Ver
channel_hint|Hold OK to add or remove a favourite|Mantén premut OK per afegir o treure un preferit|Mantén pulsado OK para añadir o quitar un favorito
welcome|Welcome to Finestra|Benvingut a Finestra|Bienvenido a Finestra
choose_login|How do you connect to your provider?|Com et connectes al teu proveïdor?|¿Cómo te conectas a tu proveedor?
xtream|Xtream Codes|Xtream Codes|Xtream Codes
xtream_desc|Server, username and password|Servidor, usuari i contrasenya|Servidor, usuario y contraseña
m3u_link|M3U link|Enllaç M3U|Enlace M3U
m3u_link_desc|A playlist address|L\\'adreça d\\'una llista|La dirección de una lista
m3u_file|M3U file|Fitxer M3U|Archivo M3U
m3u_file_desc|A playlist stored on this TV|Una llista desada en aquest televisor|Una lista guardada en este televisor
m3u_file_help|Open the .m3u file from a file manager, such as X-plore, and choose Finestra. The list is copied into this app.|Obre el fitxer .m3u des d\\'un gestor de fitxers, com ara X-plore, i tria Finestra. La llista es copia dins de l\\'app.|Abre el archivo .m3u desde un gestor de archivos, como X-plore, y elige Finestra. La lista se copia dentro de la app.
profile_name|Profile name|Nom del perfil|Nombre del perfil
server|Server address|Adreça del servidor|Dirección del servidor
username|Username|Usuari|Usuario
password|Password|Contrasenya|Contraseña
playlist_link|Playlist link|Enllaç de la llista|Enlace de la lista
guide_link|Guide link (optional)|Enllaç de la guia (opcional)|Enlace de la guía (opcional)
connect|Connect|Connecta|Conectar
connecting|Connecting…|S\\'està connectant…|Conectando…
save|Save|Desa|Guardar
use_xtream|This link is an Xtream account. Signing in that way also gives you descriptions, artwork and past programmes.|Aquest enllaç és un compte Xtream. Si hi entres així, també tindràs descripcions, imatges i programes anteriors.|Este enlace es una cuenta Xtream. Si entras así, también tendrás descripciones, imágenes y programas anteriores.
use_xtream_yes|Use Xtream|Fes servir Xtream|Usar Xtream
use_xtream_no|Keep as playlist|Deixa-ho com a llista|Mantener como lista
loading_catalogue|Loading your catalogue. The first time can take a few minutes.|S\\'està carregant el catàleg. El primer cop pot trigar uns minuts.|Cargando tu catálogo. La primera vez puede tardar unos minutos.
empty_section|There is nothing here yet|Encara no hi ha res|Todavía no hay nada
retry|Try again|Torna-ho a provar|Reintentar
back|Back|Enrere|Atrás
cancel|Cancel|Cancel·la|Cancelar
delete|Delete|Suprimeix|Eliminar
delete_profile|Delete “%s”? Its favourites and history are deleted too.|Vols suprimir «%s»? També se\\'n suprimiran els preferits i l\\'historial.|¿Eliminar «%s»? También se eliminarán sus favoritos y su historial.
profiles|Profiles|Perfils|Perfiles
add_profile|Add profile|Afegeix un perfil|Añadir perfil
in_use|In use|En ús|En uso
edit|Edit|Edita|Editar
switch_to|Use this profile|Fes servir aquest perfil|Usar este perfil
not_encrypted|Not encrypted|Sense xifrar|Sin cifrar
account|Account|Compte|Cuenta
expires|Expires on %s|Caduca el %s|Caduca el %s
no_expiry|No expiry date|Sense data de caducitat|Sin fecha de caducidad
connections|Connections allowed: %d|Connexions permeses: %d|Conexiones permitidas: %d
catalogue|Catalogue|Catàleg|Catálogo
refresh_now|Refresh now|Actualitza ara|Actualizar ahora
refreshing|Refreshing…|S\\'està actualitzant…|Actualizando…
updated|Updated %s|Actualitzat %s|Actualizado %s
never|Never updated|No s\\'ha actualitzat mai|Nunca actualizado
playback|Playback|Reproducció|Reproducción
audio_language|Preferred audio|Àudio preferit|Audio preferido
subtitle_language|Preferred subtitles|Subtítols preferits|Subtítulos preferidos
subtitle_size|Subtitle size|Mida dels subtítols|Tamaño de los subtítulos
small|Small|Petita|Pequeño
medium|Medium|Mitjana|Mediano
large|Large|Gran|Grande
original|Original|Original|Original
off|Off|Desactivat|Desactivado
on|On|Activat|Activado
catalan|Catalan|Català|Catalán
spanish|Spanish|Castellà|Castellano
english|English|Anglès|Inglés
match_rate|Match the TV refresh rate|Adapta la freqüència del televisor|Adaptar la frecuencia del televisor
match_rate_desc|Smoother motion. The screen may go black briefly.|Moviment més fluid. La pantalla pot quedar negra un moment.|Movimiento más fluido. La pantalla puede quedarse negra un momento.
always_decode|Always decode audio|Descodifica sempre l\\'àudio|Decodificar siempre el audio
always_decode_desc|Turn on if some films have no sound.|Activa-ho si alguna pel·lícula no té so.|Actívalo si alguna película no tiene sonido.
clear_history|Clear viewing history|Esborra l\\'historial|Borrar el historial
clear_history_ask|Clear everything under “Continue watching” and all watched marks?|Vols esborrar tot el que hi ha a «Continua mirant» i totes les marques de vist?|¿Borrar todo lo que hay en «Seguir viendo» y todas las marcas de visto?
clear|Clear|Esborra|Borrar
about|About|Quant a|Acerca de
about_text|Finestra %s. No ads and no tracking. It connects only to your provider and to the addresses your provider supplies.|Finestra %s. Sense anuncis ni seguiment. Només es connecta al teu proveïdor i a les adreces que aquest facilita.|Finestra %s. Sin anuncios ni seguimiento. Solo se conecta a tu proveedor y a las direcciones que este facilita.
audio|Audio|Àudio|Audio
subtitles|Subtitles|Subtítols|Subtítulos
audio_and_subtitles|Audio and subtitles|Àudio i subtítols|Audio y subtítulos
track|Track %d|Pista %d|Pista %d
next_episode|Next episode|Episodi següent|Episodio siguiente
next_in|Next episode in %d|Episodi següent en %d|Episodio siguiente en %d
audio_unsupported|This audio format cannot be played|Aquest format d\\'àudio no es pot reproduir|Este formato de audio no se puede reproducir
err_unreachable|Can\\'t reach the provider. Check the address and your connection.|No es pot contactar amb el proveïdor. Comprova l\\'adreça i la connexió.|No se puede contactar con el proveedor. Comprueba la dirección y la conexión.
err_rejected|The provider didn\\'t accept this username or password.|El proveïdor no ha acceptat l\\'usuari o la contrasenya.|El proveedor no ha aceptado el usuario o la contraseña.
err_expired|This account has expired.|Aquest compte ha caducat.|Esta cuenta ha caducado.
err_too_many|This account is already in use on another device.|Aquest compte ja s\\'està fent servir en un altre dispositiu.|Esta cuenta ya se está usando en otro dispositivo.
err_unavailable|This isn\\'t available right now.|Ara mateix no està disponible.|Ahora mismo no está disponible.
err_unsupported|This video format can\\'t be played.|Aquest format de vídeo no es pot reproduir.|Este formato de vídeo no se puede reproducir.
err_bad_data|The provider sent something unexpected.|El proveïdor ha enviat una resposta inesperada.|El proveedor ha enviado una respuesta inesperada.
err_empty|The provider sent an empty list, so the previous one was kept.|El proveïdor ha enviat una llista buida i s\\'ha conservat l\\'anterior.|El proveedor ha enviado una lista vacía y se ha conservado la anterior.
"""
res = os.path.join(os.path.dirname(__file__), "../app/src/main/res")
rows = [l.split("|") for l in T.strip().splitlines()]
assert all(len(r) == 4 for r in rows), [r for r in rows if len(r) != 4]
for n, d in ((1, "values"), (2, "values-ca"), (3, "values-es")):
    with open(f"{res}/{d}/strings.xml", "w") as f:
        f.write('<resources>\n' + ('    <string name="app_name" translatable="false">Finestra</string>\n' if n == 1 else ""))
        for r in rows: f.write(f'    <string name="{r[0]}">{escape(r[n])}</string>\n')
        f.write("</resources>\n")
print(len(rows), "strings")
