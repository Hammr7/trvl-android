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
          body { font-family: system-ui, sans-serif; background: #0b0c0e; color: #e8e8ea; margin: 0; padding: 24px 16px 64px; }
          h1 { font-size: 20px; margin: 0 0 4px; }
          h2 { font-size: 15px; margin: 24px 0 8px; color: #9a9aa2; text-transform: uppercase; letter-spacing: .04em; }
          p.hint { color: #9a9aa2; font-size: 13px; margin: 0 0 12px; }
          label { display: block; font-size: 13px; margin: 10px 0 4px; }
          input { width: 100%; box-sizing: border-box; background: #1c1d21; border: 1px solid #333; color: #e8e8ea;
                  border-radius: 8px; padding: 10px 12px; font-size: 15px; }
          button { background: #6d5df6; color: white; border: none; border-radius: 8px; padding: 10px 16px;
                   font-size: 15px; margin-top: 12px; }
          button.secondary { background: transparent; border: 1px solid #444; color: #e8e8ea; margin-left: 8px; }
          .card { background: #141518; border: 1px solid #222; border-radius: 12px; padding: 16px; margin-bottom: 16px; }
          .saved { color: #7ee787; font-size: 13px; }
          .error { color: #f85149; font-size: 13px; }
          select { width: 100%; box-sizing: border-box; background: #1c1d21; border: 1px solid #333; color: #e8e8ea;
                   border-radius: 8px; padding: 10px 12px; font-size: 15px; }
          label.check { display: flex; gap: 8px; align-items: center; font-size: 15px; }
          label.check input { width: auto; }
        </style>
        </head>
        <body>
        <h1>trvl</h1>
        <p class="hint">Esta página solo funciona mientras el diálogo de "Configurar desde el móvil" está abierto en la TV.</p>
        <div id="root">Cargando…</div>
        <script>
        const key = location.hash.slice(1);
        const api = (method, body) => fetch('/api/settings', {
          method, headers: {'Authorization': 'Bearer ' + key, 'Content-Type': 'application/json'},
          body: body ? JSON.stringify(body) : undefined,
        }).then(async r => {
          if (!r.ok) throw new Error((await r.json().catch(() => ({}))).error || r.statusText);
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
        const card = (title, hint, ...children) =>
          el('div', {className: 'card'}, el('h2', {}, title), hint ? el('p', {className: 'hint'}, hint) : '', ...children);
        const COLOURS = {white: 'Blanco', yellow: 'Amarillo', cyan: 'Cian', green: 'Verde', magenta: 'Magenta', red: 'Rojo', blue: 'Azul', black: 'Negro'};
        const FONTS = {default: 'Normal', condensed: 'Estrecha', serif: 'Serif', mono: 'Monoespaciada', casual: 'Informal'};
        let poll = null;

        function render(doc) {
          const root = document.getElementById('root');
          root.innerHTML = '';
          clearTimeout(poll);
          // While the TV syncs the catalog, refresh this page until it's done.
          if (doc.catalog.syncing) poll = setTimeout(() => api('GET').then(render).catch(() => {}), 3000);

          const zip = el('input', {placeholder: 'https://…', inputMode: 'url'});
          root.append(card('Catálogo', 'Importa el catálogo y el proveedor desde un addon de Kodi. Basta la dirección de la web: se usa la versión más reciente. El addon no se instala ni se ejecuta.',
            el('label', {}, 'Dirección de la web o del ZIP del addon (https)'), zip,
            el('button', {disabled: doc.catalog.syncing, onclick: () => { if (zip.value.trim()) save({catalog: {importUrl: zip.value}}, 'Importando…'); }}, 'Importar y actualizar'),
            el('button', {className: 'secondary', disabled: doc.catalog.syncing, onclick: () => save({catalog: {refresh: true}})},
              doc.catalog.syncing ? 'Actualizando…' : 'Actualizar ahora'),
            el('label', {}, ''),
            check('Actualizar en segundo plano (cada día, con Wi-Fi y batería no baja)', doc.catalog.backgroundSync,
              v => save({catalog: {backgroundSync: v}})),
          ));

          const provider = doc.provider;
          const url = el('input', {value: provider.url, placeholder: 'https://…'});
          const agent = el('input', {value: provider.userAgent});
          const client = el('input', {value: provider.client});
          const version = el('input', {value: provider.version});
          const secret = el('input', {type: 'password', placeholder: provider.hasSecret ? '(sin cambios)' : ''});
          root.append(card('Proveedor del catálogo', 'El servicio que convierte los enlaces del catálogo en archivos reproducibles. Lo guardado se almacena cifrado.',
            el('label', {}, 'Dirección (https://…)'), url,
            el('label', {}, 'Nombre del cliente'), client,
            el('label', {}, 'Versión del cliente'), version,
            el('label', {}, 'User-Agent'), agent,
            el('label', {}, 'Secreto'), secret,
            el('button', {onclick: () => {
              const body = {url: url.value, userAgent: agent.value, client: client.value, version: version.value};
              if (secret.value.trim()) body.secret = secret.value;
              save({provider: body});
            }}, 'Guardar'),
          ));

          root.append(card('Proveedores de contenido', 'Los servicios que desbloquean los enlaces para reproducirlos.', ...doc.debrid.flatMap(d => {
            const input = el('input', {type: 'password', placeholder: d.hasKey ? '(sin cambios)' : 'API key'});
            return [
              el('label', {}, d.label + ' (la API key está en ' + d.keyPage + ')'),
              input,
              el('button', {onclick: () => { if (input.value.trim()) save({debrid: {[d.id]: input.value}}); }}, 'Guardar'),
              d.hasKey ? el('button', {className: 'secondary', onclick: () => save({debrid: {[d.id]: ''}})}, 'Quitar') : '',
            ];
          })));

          // A catalog poll must not replace an account form while a password is being typed.
          const rb = doc.reborn;
          const rbUrl = el('input', {type:'url', value:rb.url, placeholder:'HTTPS'});
          const rbKey = el('input', {type:'password', autocomplete:'new-password', placeholder:rb.hasKey ? '(sin cambios)' : 'API key'});
          const rbOn = el('input', {type:'checkbox', checked:rb.enabled});
          const nbOn = el('input', {type:'checkbox', checked:rb.nebula});
          root.append(card('Catálogos', 'Si cambias la URL, introduce la nueva clave.',
            el('label',{}, nbOn, 'Nebula'), el('label',{}, rbOn, 'Reborn'), rbUrl, rbKey,
            el('button',{onclick:()=>save({reborn:{url:rbUrl.value,key:rbKey.value,enabled:rbOn.checked,nebula:nbOn.checked}})},'Guardar')));
          const servers = doc.usenet;
          const forms = el('div', {oninput: () => clearTimeout(poll)});
          const total = el('input', {type:'number', value:doc.usenetLimit, min:1, max:50});
          forms.append(card('Conexiones totales', 'Máximo entre todos los servidores (1–50).', total,
            el('button', {onclick: () => save({usenetLimit:Number(total.value)})}, 'Guardar')));
          function serverForm(server, index) {
            const field = (value, type = 'text') => el('input', {type, value, autocomplete: 'off'});
            const name = field(server.name), host = field(server.host), port = field(server.port, 'number');
            const user = field(server.user), password = field('', 'password');
            const connections = field(server.connections, 'number');
            const role = select([['parallel', 'Paralelo'], ['backup', 'Respaldo']], server.role, () => {});
            const enabled = el('input', {type: 'checkbox', checked: server.enabled});
            const submit = () => {
              const updated = {...server, name: name.value.trim() || host.value.trim(), host: host.value.trim(),
                port: Number(port.value), user: user.value.trim(), connections: Number(connections.value),
                role: role.value, enabled: enabled.checked};
              if (password.value) updated.password = password.value;
              const usenet = servers.slice();
              usenet[index] = updated;
              save({usenet});
            };
            forms.append(card(server.name || 'Nuevo servidor Usenet', 'Solo TLS. Al cambiar servidor, puerto o usuario, introduce la contraseña de nuevo.',
              el('label', {}, 'Nombre'), name, el('label', {}, 'Servidor'), host, el('label', {}, 'Puerto'), port,
              el('label', {}, 'Usuario'), user, el('label', {}, server.id ? 'Contraseña (en blanco para conservar)' : 'Contraseña'), password,
              el('label', {}, 'Conexiones'), connections, el('label', {}, 'Prioridad'), role,
              el('label', {className: 'check'}, enabled, 'Activo'),
              el('button', {onclick: submit}, 'Guardar'),
              server.id ? el('button', {onclick: () => save({usenet: servers.filter(s => s.id !== server.id)})}, 'Eliminar') : ''));
          }
          servers.forEach(serverForm);
          const add = el('button', {onclick: () => {
            clearTimeout(poll);
            add.disabled = true;
            serverForm({name:'', host:'', port:563, user:'', connections:doc.usenetDefaultConnections, role:'parallel', enabled:true}, servers.length);
          }}, 'Añadir servidor');
          root.append(card('Usenet', 'Los servidores de respaldo se prueban en orden.', forms, add));
          const tmdbInput = el('input', {type: 'password', placeholder: doc.tmdb.hasKey ? '(sin cambios)' : 'API key o token Bearer'});
          root.append(card('TMDB', 'Tu propia API key de TMDB (v3) o token Bearer (v4), para los logos de los títulos.',
            tmdbInput,
            el('button', {onclick: () => { if (tmdbInput.value.trim()) save({tmdb: {key: tmdbInput.value}}); }}, 'Guardar'),
            doc.tmdb.hasKey ? el('button', {className: 'secondary', onclick: () => save({tmdb: {key: ''}})}, 'Quitar') : '',
          ));

          if (doc.language) root.append(card('Idioma', 'El idioma de la app en la TV.',
            select([['', 'Automático'], ['es', 'Español'], ['en', 'English']], doc.language.tag, v => save({language: {tag: v}})),
          ));

          const pb = doc.playback;
          root.append(card('Reproducción', 'Qué archivo elige el botón Reproducir.',
            el('label', {}, 'Idioma del audio'),
            select([['es', 'Español'], ['en', 'Inglés']], pb.audioLanguage, v => save({playback: {audioLanguage: v}})),
            el('label', {}, 'Calidad máxima'),
            select([['', 'La del dispositivo'], ['FHD', '1080p'], ['UHD', '4K']], pb.maxQuality, v => save({playback: {maxQuality: v}})),
            el('label', {}, ''),
            check('Preferir Atmos', pb.preferAtmos, v => save({playback: {preferAtmos: v}})),
            check('Preferir Remux', pb.preferRemux, v => save({playback: {preferRemux: v}})),
            ...(pb.engine ? [el('label', {}, 'Motor del reproductor'),
            select([['EXO', 'ExoPlayer'], ['MPV', 'MPV (experimental)']], pb.engine, v => save({playback: {engine: v}}))] : []),
            el('label', {}, 'Amplificar volumen (solo audio decodificado, no Dolby/DTS sin tocar)'),
            select(pb.volumeBoostOptions.map(v => [v, v + ' %']), pb.volumeBoost, v => save({playback: {volumeBoost: Number(v)}})),
            el('label', {}, 'Dolby Vision perfil 7'),
            check('Convertir a 8.1 si hace falta', pb.dolbyVisionConvert, v => save({playback: {dolbyVisionConvert: v}})),
            ...(pb.matchFrameRate === undefined ? [] : [
              el('label', {}, 'Frecuencia de la pantalla (la TV se queda en negro 1–2 s en cada cambio)'),
              check('Igualar a la del vídeo', pb.matchFrameRate, v => save({playback: {matchFrameRate: v}})),
            ]),
          ));

          const sb = doc.subtitles, o = sb.options;
          const pct = list => list.map(v => [v, v + ' %']);
          const named = (list, names) => list.map(v => [v, names[v] || v]);
          const sub = (name, num) => v => save({subtitles: {[name]: num ? Number(v) : v}});
          root.append(card('Subtítulos', 'Cómo se ven los subtítulos en el reproductor.',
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
        }

        function save(partial, busyText) {
          if (busyText) document.getElementById('root').prepend(el('p', {className: 'saved'}, busyText));
          api('POST', partial).then(render).catch(e => {
            const root = document.getElementById('root');
            const msg = el('p', {className: 'error'}, e.message);
            root.prepend(msg);
            setTimeout(() => msg.remove(), 4000);
          });
        }

        api('GET').then(render).catch(e => {
          document.getElementById('root').textContent = 'Error: ' + e.message;
        });
        </script>
        </body>
        </html>
    """.trimIndent()
}
