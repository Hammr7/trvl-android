package com.trvl.app.remote

/**
 * The phone page served at "/": no settings in the markup, only in the API responses. The key comes from the
 * URL fragment (never sent to the server by the browser) and is attached as a Bearer header on every request.
 */
object RemotePage {
    val html = """
        <!DOCTYPE html>
        <html lang="es">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <title>trvl</title>
        <style>
          /* The app's theme: the values come with the settings (PageTheme.kt); these are the default one's. */
          :root { --bg: #0b0c0e; --surface: #17191c; --field: #22252a; --line: #30343a; --text: #ffffff; --accent-fill: #6d5df6; --on-accent: #ffffff;
                  --accent-text: #b8b0fa; --error: #ff5c5c; --ok: #7ee787; --scheme: dark; --r-card: 12px; --r-field: 8px; --r-button: 999px; --font: system-ui, sans-serif;
                  --soft: color-mix(in srgb, var(--text) 70%, transparent); color-scheme: var(--scheme); accent-color: var(--accent-fill); }
          body { font-family: var(--font); background: var(--bg); color: var(--text); margin: 0; padding: 24px 16px 64px; }
          h1 { font-size: 20px; margin: 0 0 4px; }
          h2 { font-size: 15px; margin: 24px 0 8px; color: var(--soft); text-transform: uppercase; letter-spacing: .04em; }
          p.hint { color: var(--soft); font-size: 13px; margin: 0 0 12px; }
          label { display: block; font-size: 13px; margin: 10px 0 4px; }
          input { font-family: inherit; width: 100%; box-sizing: border-box; background: var(--field); border: 1px solid var(--line); color: var(--text);
                  border-radius: var(--r-field); padding: 10px 12px; font-size: 15px; }
          button { background: var(--accent-fill); color: var(--on-accent); font-family: inherit; border: none; border-radius: var(--r-button); padding: 10px 16px;
                   font-size: 15px; margin-top: 12px; }
          button.secondary { background: transparent; border: 1px solid var(--line); color: var(--text); margin-left: 8px; }
          .order { display: flex; align-items: center; margin-bottom: 8px; font-size: 15px; }
          .order span { flex: 1; }
          .order button { margin-top: 0; }
          button.back { background: transparent; color: var(--accent-text); padding: 8px 0; margin: 8px 0; }
          .list { background: var(--surface); border: 1px solid var(--line); border-radius: var(--r-card); overflow: hidden; margin-top: 16px; }
          button.row { display: flex; justify-content: space-between; width: 100%; background: transparent; color: var(--text);
                       border-radius: 0; padding: 16px; margin: 0; font-size: 16px; text-align: left; }
          button.row + button.row { border-top: 1px solid var(--line); }
          .card { background: var(--surface); border: 1px solid var(--line); border-radius: var(--r-card); padding: 16px; margin-bottom: 16px; }
          .saved { color: var(--ok); font-size: 13px; }
          .error { color: var(--error); font-size: 13px; }
          #status { position: sticky; top: 0; background: var(--bg); margin: 0; }
          #status:not(:empty) { padding: 8px 0; }
          p:empty { margin: 0; }
          select { font-family: inherit; width: 100%; box-sizing: border-box; background: var(--field); border: 1px solid var(--line); color: var(--text);
                   border-radius: var(--r-field); padding: 10px 12px; font-size: 15px; }
          label.check { display: flex; gap: 8px; align-items: center; font-size: 15px; }
          label.check input { width: auto; }
        </style>
        </head>
        <body>
        <h1>trvl</h1>
        <p class="hint">Esta página solo funciona mientras el diálogo de "Configurar desde el móvil" está abierto en la TV.</p>
        <p id="status"></p>
        <div id="root">Cargando…</div>
        <script>
        const key = location.hash.slice(1);
        // What a service said about a key, in words. saving: it was a new one.
        const verdict = ({service, result}, saving) => ({
          OK: service + ': funciona.',
          NOT_PREMIUM: service + ': la clave es correcta, pero la cuenta no es premium.',
          REFUSED: service + (saving ? ' rechaza esta clave y no se ha guardado. Cópiala otra vez.' : ' rechaza esta clave o estos datos. Introdúcelos de nuevo.'),
          UNKNOWN: (saving ? 'Guardada sin comprobar: ' : 'No se ha podido comprobar: ') + service + ' no ha dado una respuesta clara.',
        })[result];
        const api = (method, body) => fetch('/api/settings', {
          method, headers: {'Authorization': 'Bearer ' + key, 'Content-Type': 'application/json; charset=utf-8'},
          body: body ? JSON.stringify(body) : undefined,
        }).then(async r => {
          if (!r.ok) {
            const answer = await r.json().catch(() => ({}));
            throw new Error((answer.checked || []).map(c => verdict(c, true)).join(' ') || answer.error || r.statusText);
          }
          return r.json();
        });

        function el(tag, props, ...children) {
          const e = document.createElement(tag);
          Object.assign(e, props);
          children.forEach(c => e.append(c));
          return e;
        }

        const select = (options, value, onchange) => {
          const e = el('select', {onchange: () => onchange(e.value)});
          options.forEach(([v, label]) => e.append(el('option', {value: v, selected: String(v) === String(value)}, label)));
          return e;
        };
        const check = (text, checked, onchange) => {
          const box = el('input', {type: 'checkbox', checked, onchange: () => onchange(box.checked)});
          return el('label', {className: 'check'}, box, text);
        };
        // Audio and subtitles by preference: one row each to move or remove, and a form for a new one.
        const newCombo = {audio: 'original', onlyOriginal: false, subtitles: ''};
        const combos = (choices, list, onchange) => {
          const audios = [['original', 'Versión original'], ...choices], subs = [['', 'Sin subtítulos'], ...choices];
          const named = (options, code) => (options.find(([c]) => c === code) || [code, code])[1];
          const swap = i => { const l = list.slice(); [l[i - 1], l[i]] = [l[i], l[i - 1]]; onchange(l); };
          const button = (text, label, onclick) => el('button', {className: 'secondary', ariaLabel: label, onclick}, text);
          const only = check('Solo si es el idioma original', newCombo.onlyOriginal, v => { newCombo.onlyOriginal = v; });
          const showOnly = () => { only.style.display = newCombo.audio === 'original' ? 'none' : ''; };
          showOnly();
          return el('div', {}, ...list.map((c, i) => {
            const name = named(audios, c.audio) + (c.onlyOriginal ? ' (solo si es el original)' : '') + ' · ' +
              (c.subtitles ? 'Subtítulos: ' : '') + named(subs, c.subtitles);
            return el('div', {className: 'order'}, el('span', {}, (i + 1) + '. ' + name),
              i > 0 ? button('↑', 'Subir ' + name, () => swap(i)) : '',
              i < list.length - 1 ? button('↓', 'Bajar ' + name, () => swap(i + 1)) : '',
              button('Quitar', 'Quitar ' + name, () => onchange(list.filter(x => x !== c))));
          }),
            el('label', {}, 'Nueva combinación: audio'),
            select(audios, newCombo.audio, v => { newCombo.audio = v; showOnly(); }), only,
            el('label', {}, 'Nueva combinación: subtítulos'),
            select(subs, newCombo.subtitles, v => { newCombo.subtitles = v; }),
            el('button', {onclick: () => {
              const c = {...newCombo, onlyOriginal: newCombo.onlyOriginal && newCombo.audio !== 'original'};
              if (!list.some(x => x.audio === c.audio && x.onlyOriginal === c.onlyOriginal && x.subtitles === c.subtitles)) onchange([...list, c]);
            }}, 'Añadir combinación'));
        };
        const card = (title, hint, ...children) =>
          el('div', {className: 'card'}, el('h2', {}, title), hint ? el('p', {className: 'hint'}, hint) : '', ...children);
        const NOTICE = 'trvl no incluye ni aloja contenido. Los catálogos son de terceros, sin relación con trvl. Usa solo contenido al que tengas derecho.';
        const COLOURS = {white: 'Blanco', yellow: 'Amarillo', cyan: 'Cian', green: 'Verde', magenta: 'Magenta', red: 'Rojo', blue: 'Azul', black: 'Negro'};
        const FONTS = {default: 'Normal', condensed: 'Estrecha', serif: 'Serif', mono: 'Monoespaciada', casual: 'Informal'};
        // What has been typed and not saved yet, by field: the page is rebuilt after every save, and this survives it.
        const drafts = {};
        const input = (id, value, props) => {
          const e = el('input', {id, value: id in drafts ? drafts[id] : value, ...props});
          e.oninput = () => { drafts[id] = e.value; };
          return e;
        };
        let poll = null, last = null, providerType = 'nebula';
        // The section open, or null for the list of them.
        let section = history.state && history.state.section;
        function show(name) {
          section = name;
          if (!last) return;
          document.getElementById('status').textContent = '';
          render(last);
          scrollTo(0, 0);
        }
        addEventListener('popstate', e => show(e.state && e.state.section));

        // While the TV syncs the catalog only this card changes, so nobody is interrupted while typing.
        function showSync(catalog) {
          clearTimeout(poll);
          last.catalog = catalog;
          const again = () => { poll = setTimeout(() => api('GET').then(d => showSync(d.catalog)).catch(again), 3000); };
          if (catalog.syncing) again();
          const adding = document.getElementById('add-provider');
          if (!adding) return; // another section is open
          adding.disabled = catalog.syncing;
          // Only there once a Nebula provider is.
          const refresh = document.getElementById('refresh');
          if (refresh) {
            refresh.disabled = document.getElementById('remove-nebula').disabled = catalog.syncing;
            refresh.textContent = catalog.syncing ? 'Actualizando…' : 'Actualizar ahora';
          }
          document.getElementById('sync-error').textContent =
            catalog.failed && !catalog.syncing ? 'La última actualización del catálogo ha fallado.' : '';
        }

        function render(doc) {
          last = doc;
          Object.entries(doc.theme.css).forEach(([name, value]) => document.documentElement.style.setProperty(name, value));
          const root = document.getElementById('root');
          const focused = document.activeElement && document.activeElement.id;
          root.innerHTML = '';
          // The TV's own Settings sections, in its order.
          const groups = {};
          const put = (group, c) => { (groups[group] = groups[group] || []).push(c); };

          const rb = doc.reborn;
          const catalogs = change => save({reborn: {url: rb.url, enabled: rb.enabled, nebula: rb.nebula, ...change}});
          const none = !doc.catalog.nebula && !rb.url;
          put('Catálogo', card('Catálogo', 'Los proveedores activos se muestran como un solo catálogo.',
            none ? el('p', {}, 'Todavía no hay ningún proveedor.') : '',
            ...(doc.catalog.nebula ? [
              el('label', {}, 'Nebula'),
              check('Activo', rb.nebula, v => catalogs({nebula: v})),
              el('button', {id: 'refresh', onclick: () => save({catalog: {refresh: true}})}),
              el('button', {id: 'remove-nebula', className: 'secondary', onclick: () => save({catalog: {removeNebula: true}})}, 'Quitar'),
            ] : []),
            ...(rb.url ? [
              el('label', {}, 'Reborn · ' + rb.url),
              check('Activo', rb.enabled, v => catalogs({enabled: v})),
              checkButton({service: 'REBORN'}),
              el('button', {className: 'secondary', onclick: () => catalogs({url: '', enabled: false})}, 'Quitar'),
            ] : []),
            el('p', {id: 'sync-error', className: 'error'}),
            ...(doc.catalog.nebula ? [
              check('Actualizar en segundo plano (cada día, con Wi-Fi y batería no baja)', doc.catalog.backgroundSync,
                v => save({catalog: {backgroundSync: v}})),
            ] : []),
          ));

          const prUrl = input('prUrl', '', {placeholder: 'https://…', inputMode: 'url'});
          const prKey = input('prKey', '', {type: 'password', autocomplete: 'new-password', placeholder: 'API key'});
          const nebula = providerType === 'nebula';
          put('Catálogo', card('Añadir proveedor', 'Añadir otro del mismo tipo sustituye al anterior.',
            el('label', {}, 'Tipo'),
            select([['nebula', 'Nebula'], ['reborn', 'Reborn']], providerType, v => { providerType = v; render(last); }),
            el('label', {}, 'Dirección (https)'), prUrl,
            ...(nebula ? [] : [el('label', {}, 'Clave API'), prKey]),
            el('button', {id: 'add-provider', onclick: () => {
              if (!prUrl.value.trim()) return;
              // Asked once, as on the TV, which refuses to add a catalog without it.
              if (!last.catalog.noticeAccepted && !confirm(NOTICE)) return;
              if (nebula) save({catalog: {importUrl: prUrl.value, acceptNotice: true}}, ['prUrl'], 'Añadiendo…');
              else save({reborn: {url: prUrl.value, key: prKey.value.trim(), enabled: true, nebula: rb.nebula}, catalog: {acceptNotice: true}}, ['prUrl', 'prKey']);
            }}, 'Añadir proveedor'),
          ));

          put('Proveedores de contenido', card('Proveedores de contenido', 'Los servicios que desbloquean los enlaces para reproducirlos.', ...doc.debrid.flatMap(d => {
            const id = 'debrid-' + d.id;
            const field = input(id, '', {type: 'password', placeholder: d.hasKey ? '(sin cambios)' : 'API key'});
            return [
              el('label', {}, d.label + ' (la API key está en ' + d.keyPage + ')'),
              field,
              el('button', {onclick: () => { if (field.value.trim()) save({debrid: {[d.id]: field.value}}, [id], 'Comprobando…'); }}, 'Guardar'),
              d.hasKey ? checkButton({service: d.id}) : '',
              d.hasKey ? el('button', {className: 'secondary', onclick: () => save({debrid: {[d.id]: ''}}, [id])}, 'Quitar') : '',
            ];
          })));

          const servers = doc.usenet;
          const forms = el('div', {});
          const total = input('usenetLimit',doc.usenetLimit,{type:'number', min:1, max:50});
          forms.append(card('Conexiones totales', 'Máximo entre todos los servidores (1–50).', total,
            el('button', {onclick: () => save({usenetLimit:Number(total.value)},['usenetLimit'])}, 'Guardar')));
          function serverForm(server, index) {
            const ids = [];
            const field = (value, type = 'text') => {
              const id = 'usenet-' + (server.id || 'new') + '-' + ids.length;
              ids.push(id);
              return input(id,value,{type, autocomplete:'off'});
            };
            const name = field(server.name), host = field(server.host), port = field(server.port, 'number');
            const user = field(server.user), password = field('', 'password');
            const connections = field(server.connections, 'number');
            const role = select([['parallel', 'Paralelo'], ['backup', 'Respaldo']], server.role, () => {});
            const enabled = el('input', {type: 'checkbox', checked: server.enabled});
            const typed = () => {
              const updated = {...server, name: name.value.trim() || host.value.trim(), host: host.value.trim(),
                port: Number(port.value), user: user.value.trim(), connections: Number(connections.value),
                role: role.value, enabled: enabled.checked};
              if (password.value) updated.password = password.value;
              return updated;
            };
            const submit = () => {
              const usenet = servers.slice();
              usenet[index] = typed();
              save({usenet}, ids);
            };
            forms.append(card(server.name || 'Nuevo servidor Usenet', 'Solo TLS. Al cambiar servidor, puerto o usuario, introduce la contraseña de nuevo.',
              el('label', {}, 'Nombre'), name, el('label', {}, 'Servidor'), host, el('label', {}, 'Puerto'), port,
              el('label', {}, 'Usuario'), user, el('label', {}, server.id ? 'Contraseña (en blanco para conservar)' : 'Contraseña'), password,
              el('label', {}, 'Conexiones'), connections, el('label', {}, 'Prioridad'), role,
              el('label', {className: 'check'}, enabled, 'Activo'),
              el('button', {onclick: submit}, 'Guardar'),
              checkButton(() => ({service: 'USENET', server: typed()})),
              server.id ? el('button', {onclick: () => save({usenet: servers.filter(s => s.id !== server.id)})}, 'Eliminar') : ''));
          }
          servers.forEach(serverForm);
          const add = el('button', {onclick: () => {
            add.disabled = true;
            serverForm({name:'', host:'', port:563, user:'', connections:doc.usenetDefaultConnections, role:'parallel', enabled:true}, servers.length);
          }}, 'Añadir servidor');
          put('Proveedores de contenido', card('Usenet', 'Los servidores de respaldo se prueban en orden.', forms, add));
          const tmdbInput = input('tmdb', '', {type: 'password', placeholder: doc.tmdb.hasKey ? '(sin cambios)' : 'API key o token Bearer'});
          put('TMDB', card('TMDB', 'Tu propia API key de TMDB (v3) o token Bearer (v4), para los logos de los títulos.',
            tmdbInput,
            el('button', {onclick: () => { if (tmdbInput.value.trim()) save({tmdb: {key: tmdbInput.value}}, ['tmdb'], 'Comprobando…'); }}, 'Guardar'),
            doc.tmdb.hasKey ? checkButton({service: 'TMDB'}) : '',
            doc.tmdb.hasKey ? el('button', {className: 'secondary', onclick: () => save({tmdb: {key: ''}}, ['tmdb'])}, 'Quitar') : '',
          ));

          if (doc.language) put('Interfaz', card('Idioma', 'El idioma de la app en la TV.',
            select([['', 'Automático'], ['es', 'Español'], ['en', 'English']], doc.language.tag, v => save({language: {tag: v}})),
          ));

          const themeFile = el('input', {type: 'file', accept: '.tokens,.json,application/design-tokens+json,application/json', onchange: () => {
            const f = themeFile.files[0];
            if (!f) return;
            // Without its spaces, so a file set out for reading fits too. One that isn't JSON goes as it is: the TV says what is wrong.
            f.text().then(text => { try { return JSON.stringify(JSON.parse(text)); } catch (_) { return text; } })
              .then(text => save({theme: {import: text, fileName: f.name}}));
          }});
          themeFile.style.display = 'none';
          put('Interfaz', card('Tema', 'Los colores, las formas y la distribución de la app. Cambia al momento, también en esta página.',
            select(doc.theme.choices, doc.theme.id, v => save({theme: {id: v}})),
            el('p', {className: 'hint'}, 'Exporta el tema elegido para cambiarlo en un ordenador, o importa uno. Son archivos estándar de design tokens (.tokens.json). Uno importado con el mismo nombre sustituye al anterior.'),
            themeFile,
            el('button', {className: 'secondary', onclick: () => {
              const url = URL.createObjectURL(new Blob([doc.theme.file], {type: 'application/design-tokens+json'}));
              const a = el('a', {href: url, download: doc.theme.fileName});
              document.body.append(a); a.click(); a.remove();
              setTimeout(() => URL.revokeObjectURL(url), 60000);
            }}, 'Exportar'),
            el('button', {className: 'secondary', onclick: () => themeFile.click()}, 'Importar'),
            doc.theme.imported ? el('button', {className: 'secondary', onclick: () => save({theme: {remove: doc.theme.id}})}, 'Quitar') : '',
          ));

          put('Interfaz', card('Interfaz', 'Automática la elige según el dispositivo. Cámbiala si trvl no reconoce tu TV box. Al cambiar de interfaz puede cerrarse esta página.',
            select([['AUTO', 'Automática'], ['TV', 'TV (mando)'], ['TOUCH', 'Móvil o tablet']], doc.interface.mode, v => save({interface: {mode: v}})),
          ));

          const LOGOS = {SPAIN: 'Español (España)', ORIGINAL: 'Idioma original', LATIN_AMERICA: 'Español (Latinoamérica)', ENGLISH: 'Inglés', TEXT: 'Título en texto'};
          const logos = doc.tmdb.logos;
          const logoUp = i => { const l = logos.slice(); [l[i - 1], l[i]] = [l[i], l[i - 1]]; save({tmdb: {logos: l}}); };
          const arrow = (text, label, onclick) => el('button', {className: 'secondary', ariaLabel: label, onclick}, text);
          put('TMDB', card('Logos de los títulos', 'trvl usa el primero que tenga cada título. Lo que vaya después de «Título en texto» no se usa. Necesita tu clave de TMDB.',
            ...logos.map((k, i) => el('div', {className: 'order'}, el('span', {}, (i + 1) + '. ' + LOGOS[k]),
              i > 0 ? arrow('↑', 'Subir ' + LOGOS[k], () => logoUp(i)) : '',
              i < logos.length - 1 ? arrow('↓', 'Bajar ' + LOGOS[k], () => logoUp(i + 1)) : '')),
          ));

          const pb = doc.playback;
          put('Reproducción', card('Reproducción', 'Qué archivo elige el botón Reproducir y cómo se reproduce.',
            el('label', {}, 'Audio y subtítulos, por orden: se reproduce con la primera que tenga el archivo'),
            combos(doc.languageChoices, pb.combos, v => save({playback: {combos: v}})),
            el('label', {}, 'En las combinaciones sin subtítulos'),
            check('Mostrar los forzados (lo que se dice en otro idioma)', pb.forcedSubtitles, v => save({playback: {forcedSubtitles: v}})),
            el('label', {}, 'Calidad máxima'),
            select([['', 'La del dispositivo'], ['FHD', '1080p'], ['UHD', '4K']], pb.maxQuality, v => save({playback: {maxQuality: v}})),
            el('label', {}, ''),
            check('Preferir Atmos', pb.preferAtmos, v => save({playback: {preferAtmos: v}})),
            check('Preferir Remux', pb.preferRemux, v => save({playback: {preferRemux: v}})),
            ...(pb.engine ? [el('label', {}, 'Motor del reproductor'),
            select([['EXO', 'ExoPlayer'], ['MPV', 'MPV (experimental)']], pb.engine, v => save({playback: {engine: v}}))] : []),
            el('label', {}, 'Decodificar el audio (si un vídeo no se oye, prueba Por software; así no sale Dolby/DTS sin tocar)'),
            select([['AUTO', 'Automático'], ['DEVICE', 'Dispositivo'], ['SOFTWARE', 'Por software']], pb.audioDecoding, v => save({playback: {audioDecoding: v}})),
            el('label', {}, 'Amplificar volumen (solo audio decodificado, no Dolby/DTS sin tocar)'),
            select(pb.volumeBoostOptions.map(v => [v, v + ' %']), pb.volumeBoost, v => save({playback: {volumeBoost: Number(v)}})),
            el('label', {}, 'Dolby Vision perfil 7'),
            check('Convertir a 8.1 si hace falta', pb.dolbyVisionConvert, v => save({playback: {dolbyVisionConvert: v}})),
            ...(pb.matchFrameRate === undefined ? [] : [
              el('label', {}, 'Frecuencia de la pantalla (la TV se queda en negro 1–2 s en cada cambio)'),
              check('Igualar a la del vídeo', pb.matchFrameRate, v => save({playback: {matchFrameRate: v}})),
              el('label', {}, 'Resolución de la pantalla (los vídeos de 1080p o menos los amplía la TV)'),
              check('Igualar a la del vídeo', pb.matchResolution, v => save({playback: {matchResolution: v}})),
            ]),
          ));

          const sb = doc.subtitles, o = sb.options;
          const pct = list => list.map(v => [v, v + ' %']);
          const named = (list, names) => list.map(v => [v, names[v] || v]);
          const sub = (name, num) => v => save({subtitles: {[name]: num ? Number(v) : v}});
          put('Subtítulos', card('Subtítulos', 'Cómo se ven los subtítulos en el reproductor.',
            el('label', {}, 'Tamaño'), select(pct(o.size), sb.size, sub('size', true)),
            el('label', {}, 'Color del texto'), select(named(o.colour, COLOURS), sb.text, sub('text')),
            el('label', {}, 'Opacidad del texto'), select(pct(o.textOpacity), sb.textOpacity, sub('textOpacity', true)),
            el('label', {}, 'Color del fondo'), select(named(o.colour, COLOURS), sb.background, sub('background')),
            el('label', {}, 'Opacidad del fondo'), select(pct(o.backgroundOpacity), sb.backgroundOpacity, sub('backgroundOpacity', true)),
            el('label', {}, 'Fuente'), select(named(o.font, FONTS), sb.font, sub('font')),
            el('label', {}, 'Subtítulos ASS/SSA'),
            check('Mantener el estilo del archivo (fuentes, posiciones, efectos); desactivado: usar el estilo de arriba',
              sb.assFileStyle, v => save({subtitles: {assFileStyle: v}})),
          ));

          if (doc.app) put('Actualizaciones', card('Actualizaciones', 'Si hay una versión nueva, trvl te avisa en la TV; nunca se instala sola.',
            check('Buscar versiones nuevas al abrir la app', doc.app.updateCheck, v => save({app: {updateCheck: v}})),
          ));

          if (groups[section]) {
            root.append(el('button', {className: 'back', onclick: () => history.back()}, '‹ Ajustes'), ...groups[section]);
          } else {
            root.append(el('div', {className: 'list'}, ...Object.keys(groups).map(name =>
              el('button', {className: 'row', onclick: () => {
                // The same address: its fragment carries the key. Only so that the phone's Back returns to the list.
                history.pushState({section: name}, '');
                show(name);
              }}, el('span', {}, name), el('span', {}, '›')))));
          }
          showSync(doc.catalog);
          const back = focused && document.getElementById(focused);
          if (back && back.tagName === 'INPUT') { back.focus(); back.setSelectionRange(back.value.length, back.value.length); }
        }

        // fields: the text boxes this saves. What is typed in them meanwhile is newer, so it stays.
        function save(partial, fields = [], busyText) {
          const status = document.getElementById('status');
          status.className = 'saved';
          status.textContent = busyText || '';
          const sent = fields.map(id => [id, drafts[id]]);
          api('POST', partial).then(doc => {
            sent.forEach(([id, value]) => { if (drafts[id] === value) delete drafts[id]; });
            const checked = doc.checked || [];
            status.className = checked.every(c => c.result === 'OK') ? 'saved' : 'error';
            status.textContent = checked.map(c => verdict(c, !partial.check)).join(' ');
            render(doc);
          }).catch(e => {
            // Back to what the TV has: a refused choice must not look saved.
            render(last);
            status.className = 'error';
            status.textContent = e.message;
          });
        }

        // Asks a service about what is saved (or about a Usenet server as typed); saves nothing.
        const checkButton = body => el('button', {className: 'secondary', onclick: () => save({check: typeof body === 'function' ? body() : body}, [], 'Comprobando…')}, 'Comprobar');

        api('GET').then(render).catch(e => {
          document.getElementById('root').textContent = 'Error: ' + e.message;
        });
        </script>
        </body>
        </html>
    """.trimIndent()
}
