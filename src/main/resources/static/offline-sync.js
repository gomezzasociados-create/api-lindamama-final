/**
 * OFFLINE-SYNC.JS - Motor Offline-First y Sincronización Automática
 * Linda Mamá Spa - Centro de Mando & Agenda
 *
 * Funcionalidades:
 * 1. Caché persistente en IndexedDB para endpoints GET (/api/citas, /api/clientes, /api/socias, etc.)
 * 2. Cola FIFO de mutaciones offline (crear/confirmar/reagendar/cancelar citas, clientes, ventas, egresos)
 * 3. Overlay optimista en tiempo real para que la Agenda (FullCalendar) refleje cambios offline al instante
 * 4. Resolución automática de IDs temporales (tempId -> realId) al sincronizar en orden
 * 5. Sincronización automática al recuperar conexión ('online') y botón manual en navbar
 */
(function () {
    'use strict';

    if (window.__spaOfflineSyncInitialized) return;
    window.__spaOfflineSyncInitialized = true;

    const DB_NAME = 'spa_admin_offline_db';
    const DB_VERSION = 1;
    const STORE_CACHE = 'apiCache';
    const STORE_QUEUE = 'syncQueue';
    const STORE_IDMAP = 'idMap';

    const origFetch = window.fetch.bind(window);
    let dbPromise = null;
    let isSyncing = false;

    // ---------------------------------------------------------
    // 1. INDEXEDDB HELPERS
    // ---------------------------------------------------------
    function openDB() {
        if (dbPromise) return dbPromise;
        dbPromise = new Promise((resolve, reject) => {
            const req = indexedDB.open(DB_NAME, DB_VERSION);
            req.onupgradeneeded = function (e) {
                const db = e.target.result;
                if (!db.objectStoreNames.contains(STORE_CACHE)) {
                    db.createObjectStore(STORE_CACHE, { keyPath: 'key' });
                }
                if (!db.objectStoreNames.contains(STORE_QUEUE)) {
                    db.createObjectStore(STORE_QUEUE, { keyPath: 'id', autoIncrement: true });
                }
                if (!db.objectStoreNames.contains(STORE_IDMAP)) {
                    db.createObjectStore(STORE_IDMAP, { keyPath: 'tempId' });
                }
            };
            req.onsuccess = function (e) {
                resolve(e.target.result);
            };
            req.onerror = function (e) {
                reject(e.target.error);
            };
        });
        return dbPromise;
    }

    async function idbGet(storeName, key) {
        const db = await openDB();
        return new Promise((resolve, reject) => {
            const tx = db.transaction(storeName, 'readonly');
            const req = tx.objectStore(storeName).get(key);
            req.onsuccess = () => resolve(req.result);
            req.onerror = () => reject(req.error);
        });
    }

    async function idbGetAll(storeName) {
        const db = await openDB();
        return new Promise((resolve, reject) => {
            const tx = db.transaction(storeName, 'readonly');
            const req = tx.objectStore(storeName).getAll();
            req.onsuccess = () => resolve(req.result || []);
            req.onerror = () => reject(req.error);
        });
    }

    async function idbPut(storeName, value) {
        const db = await openDB();
        return new Promise((resolve, reject) => {
            const tx = db.transaction(storeName, 'readwrite');
            const req = tx.objectStore(storeName).put(value);
            req.onsuccess = () => resolve(req.result);
            req.onerror = () => reject(req.error);
        });
    }

    async function idbDelete(storeName, key) {
        const db = await openDB();
        return new Promise((resolve, reject) => {
            const tx = db.transaction(storeName, 'readwrite');
            const req = tx.objectStore(storeName).delete(key);
            req.onsuccess = () => resolve();
            req.onerror = () => reject(req.error);
        });
    }

    // ---------------------------------------------------------
    // 2. UTILIDADES DE NOTIFICACIÓN Y ESTADO UI
    // ---------------------------------------------------------
    function showOfflineToast(title, icon = 'info') {
        if (typeof Swal !== 'undefined') {
            Swal.fire({
                toast: true,
                position: 'bottom-end',
                icon: icon,
                title: title,
                showConfirmButton: false,
                timer: 3200,
                timerProgressBar: true,
                background: '#1c0229',
                color: '#ffffff'
            });
        } else {
            console.log('[OfflineSync]', title);
        }
    }

    async function updateSyncBadgeUI() {
        let pendingCount = 0;
        try {
            const queue = await idbGetAll(STORE_QUEUE);
            pendingCount = queue.length;
        } catch (e) {}

        const online = navigator.onLine;
        const navBadge = document.getElementById('offline-status-badge');
        if (navBadge) {
            if (!online) {
                navBadge.className = 'badge px-2 py-1 d-inline-flex align-items-center gap-1';
                navBadge.style.cssText = 'background: rgba(255, 152, 0, 0.2); color: #ffb74d; border: 1px solid #ff9800; cursor: default;';
                navBadge.innerHTML = pendingCount > 0
                    ? `<i class="bi bi-wifi-off"></i> Offline <span class="badge bg-warning text-dark ms-1">${pendingCount}</span>`
                    : `<i class="bi bi-wifi-off"></i> Offline`;
                navBadge.title = 'Trabajando sin conexión. Los cambios se guardan localmente.';
            } else if (isSyncing) {
                navBadge.className = 'badge px-2 py-1 d-inline-flex align-items-center gap-1';
                navBadge.style.cssText = 'background: rgba(0, 229, 255, 0.2); color: #00e5ff; border: 1px solid #00e5ff; cursor: wait;';
                navBadge.innerHTML = `<i class="bi bi-arrow-repeat"></i> Sincronizando (${pendingCount})...`;
                navBadge.title = 'Enviando cambios pendientes al servidor...';
            } else if (pendingCount > 0) {
                navBadge.className = 'badge px-2 py-1 d-inline-flex align-items-center gap-1';
                navBadge.style.cssText = 'background: rgba(255, 193, 7, 0.25); color: #ffd54f; border: 1px solid #ffc107; cursor: pointer;';
                navBadge.innerHTML = `<i class="bi bi-cloud-arrow-up"></i> Sincronizar (${pendingCount})`;
                navBadge.title = 'Click para sincronizar cambios pendientes ahora';
            } else {
                navBadge.className = 'badge px-2 py-1 d-inline-flex align-items-center gap-1';
                navBadge.style.cssText = 'background: rgba(40, 167, 69, 0.2); color: #75f094; border: 1px solid #28a745; cursor: default;';
                navBadge.innerHTML = `<i class="bi bi-wifi"></i> En línea`;
                navBadge.title = 'Conectado y sincronizado';
            }
        }

        const dashBadge = document.getElementById('dash-online-badge');
        if (dashBadge) {
            if (!online) {
                dashBadge.innerHTML = pendingCount > 0
                    ? `🟠 MODO OFFLINE (${pendingCount} PENDIENTES)`
                    : `🟠 MODO OFFLINE`;
                dashBadge.style.borderColor = '#ff9800';
            } else if (pendingCount > 0) {
                dashBadge.innerHTML = `🔄 SINCRONIZANDO (${pendingCount})...`;
                dashBadge.style.borderColor = '#00e5ff';
            } else {
                dashBadge.innerHTML = `🔥 SISTEMA EN LÍNEA`;
                dashBadge.style.borderColor = 'var(--fucsia-neon)';
            }
        }
    }

    // ---------------------------------------------------------
    // 3. OVERLAY OPTIMISTA PARA CITAS Y CLIENTES
    // ---------------------------------------------------------
    async function applyOfflineOverlay(cacheKey, baseData) {
        const queue = await idbGetAll(STORE_QUEUE);
        if (!queue || queue.length === 0) return baseData;

        if (cacheKey === '/api/clientes') {
            const list = Array.isArray(baseData) ? baseData.map(c => ({ ...c })) : [];
            for (const item of queue) {
                if (item.url === '/api/clientes/guardar' && item.method === 'POST' && item.body) {
                    try {
                        const cli = JSON.parse(item.body);
                        if (!cli.id && item.tempId) {
                            list.push({ ...cli, id: item.tempId, _offlinePending: true });
                        } else if (cli.id) {
                            const idx = list.findIndex(x => String(x.id) === String(cli.id));
                            if (idx >= 0) list[idx] = { ...list[idx], ...cli, _offlinePending: true };
                            else list.push({ ...cli, _offlinePending: true });
                        }
                    } catch (e) {}
                } else if (item.url.startsWith('/api/clientes/borrar/') && item.method === 'DELETE') {
                    const idDel = item.url.split('/').pop();
                    for (let i = list.length - 1; i >= 0; i--) {
                        if (String(list[i].id) === String(idDel)) list.splice(i, 1);
                    }
                }
            }
            return list;
        }

        if (cacheKey === '/api/citas') {
            const list = Array.isArray(baseData) ? baseData.map(c => ({ ...c })) : [];
            const cachedClientesRec = await idbGet(STORE_CACHE, '/api/clientes');
            const cachedSociasRec = await idbGet(STORE_CACHE, '/api/socias');
            const clientesList = (cachedClientesRec && Array.isArray(cachedClientesRec.data)) ? [...cachedClientesRec.data] : [];
            const sociasList = (cachedSociasRec && Array.isArray(cachedSociasRec.data)) ? cachedSociasRec.data : [];

            for (const item of queue) {
                if (item.url === '/api/clientes/guardar' && item.method === 'POST' && item.body) {
                    try {
                        const cli = JSON.parse(item.body);
                        if (!cli.id && item.tempId) {
                            clientesList.push({ ...cli, id: item.tempId });
                        }
                    } catch (e) {}
                } else if (item.url === '/api/citas' && item.method === 'POST' && item.body) {
                    try {
                        const cita = JSON.parse(item.body);
                        if (cita.cliente && cita.cliente.id != null) {
                            const foundCli = clientesList.find(cl => String(cl.id) === String(cita.cliente.id));
                            if (foundCli) cita.cliente = foundCli;
                        }
                        if (cita.socia && cita.socia.id != null) {
                            const foundSoc = sociasList.find(so => String(so.id) === String(cita.socia.id));
                            if (foundSoc) cita.socia = foundSoc;
                        }
                        cita.id = item.tempId || -Date.now();
                        cita._offlinePending = true;
                        list.push(cita);
                    } catch (e) {}
                } else if (item.url.startsWith('/api/admin/citas/confirmar/') && item.method === 'POST') {
                    const idConf = item.url.split('/').pop().split('?')[0];
                    const target = list.find(c => String(c.id) === String(idConf));
                    if (target) {
                        target.estado = 'CONFIRMADO';
                        target._offlinePending = true;
                    }
                } else if (item.url.startsWith('/api/admin/citas/reagendar/') && item.method === 'POST') {
                    const [pathPart, queryPart] = item.url.split('?');
                    const idReag = pathPart.split('/').pop();
                    const params = new URLSearchParams(queryPart || '');
                    let nuevaFecha = params.get('nuevaFecha') || '';
                    if (nuevaFecha.length === 16) nuevaFecha += ':00';
                    const target = list.find(c => String(c.id) === String(idReag));
                    if (target && nuevaFecha) {
                        target.fechaHora = nuevaFecha;
                        target._offlinePending = true;
                    }
                } else if (item.url.startsWith('/api/admin/citas/cancelar/') && item.method === 'POST') {
                    const idCanc = item.url.split('/').pop().split('?')[0];
                    for (let i = list.length - 1; i >= 0; i--) {
                        if (String(list[i].id) === String(idCanc)) list.splice(i, 1);
                    }
                } else if (item.url === '/api/admin/citas/eliminar-masivo' && item.method === 'POST' && item.body) {
                    try {
                        const ids = JSON.parse(item.body).map(String);
                        for (let i = list.length - 1; i >= 0; i--) {
                            if (ids.includes(String(list[i].id))) list.splice(i, 1);
                        }
                    } catch (e) {}
                }
            }
            return list;
        }

        return baseData;
    }

    // ---------------------------------------------------------
    // 4. ENCOLAR MUTACIÓN OFFLINE
    // ---------------------------------------------------------
    function describeRequest(url, method) {
        if (url.startsWith('/api/citas')) return 'Agendar cita';
        if (url.startsWith('/api/admin/citas/confirmar/')) return 'Confirmar cita';
        if (url.startsWith('/api/admin/citas/reagendar/')) return 'Reagendar cita';
        if (url.startsWith('/api/admin/citas/cancelar/')) return 'Cancelar cita';
        if (url.startsWith('/api/admin/citas/eliminar-masivo')) return 'Eliminar citas';
        if (url.startsWith('/api/clientes/guardar')) return 'Guardar cliente';
        if (url.startsWith('/api/pos/venta-directa')) return 'Registrar venta POS';
        if (url.startsWith('/api/pos/egresos')) return 'Registrar egreso';
        return `${method} ${url}`;
    }

    async function enqueueOfflineMutation(urlPath, method, headersObj, bodyStr) {
        let tempId = null;
        let parsedBody = null;
        if (bodyStr) {
            try { parsedBody = JSON.parse(bodyStr); } catch (e) {}
        }

        if ((urlPath === '/api/clientes/guardar' || urlPath === '/api/citas') && method === 'POST') {
            if (!parsedBody || !parsedBody.id) {
                tempId = -(Date.now() + Math.floor(Math.random() * 1000));
            }
        }

        const entry = {
            url: urlPath,
            method: method,
            headers: headersObj,
            body: bodyStr,
            tempId: tempId,
            description: describeRequest(urlPath, method),
            createdAt: Date.now()
        };

        await idbPut(STORE_QUEUE, entry);
        await updateSyncBadgeUI();
        showOfflineToast(`💾 ${entry.description} guardado offline. Se sincronizará al volver en línea.`, 'warning');

        // Construir respuesta optimista para el caller
        let respPayload = { ok: true, offlineQueued: true };
        if (tempId !== null && parsedBody) {
            respPayload = { ...parsedBody, id: tempId, _offlinePending: true };
        } else if (parsedBody) {
            respPayload = { ...parsedBody, _offlinePending: true };
        }

        return new Response(JSON.stringify(respPayload), {
            status: 200,
            headers: {
                'Content-Type': 'application/json',
                'X-Offline-Queued': 'true'
            }
        });
    }

    // ---------------------------------------------------------
    // 5. MOTOR DE SINCRONIZACIÓN FIFO
    // ---------------------------------------------------------
    async function resolveTempIdsInUrl(url, idMapObj) {
        let resolved = url;
        for (const [tId, rId] of Object.entries(idMapObj)) {
            resolved = resolved.replace(new RegExp(`/${tId}(?=\\?|$)`, 'g'), `/${rId}`);
        }
        return resolved;
    }

    function resolveTempIdsInBody(bodyStr, idMapObj) {
        if (!bodyStr) return bodyStr;
        try {
            const obj = JSON.parse(bodyStr);
            if (Array.isArray(obj)) {
                const mapped = obj.map(v => (idMapObj[String(v)] !== undefined ? idMapObj[String(v)] : v));
                return JSON.stringify(mapped);
            }
            if (obj && typeof obj === 'object') {
                if (obj.id != null && idMapObj[String(obj.id)] !== undefined) {
                    obj.id = idMapObj[String(obj.id)];
                }
                if (obj.cliente && obj.cliente.id != null && idMapObj[String(obj.cliente.id)] !== undefined) {
                    obj.cliente.id = idMapObj[String(obj.cliente.id)];
                }
                if (obj.socia && obj.socia.id != null && idMapObj[String(obj.socia.id)] !== undefined) {
                    obj.socia.id = idMapObj[String(obj.socia.id)];
                }
                return JSON.stringify(obj);
            }
        } catch (e) {}
        return bodyStr;
    }

    window.syncOfflineQueue = async function (silent = false) {
        if (isSyncing || !navigator.onLine) return;
        const queue = await idbGetAll(STORE_QUEUE);
        if (!queue || queue.length === 0) {
            await updateSyncBadgeUI();
            return;
        }

        isSyncing = true;
        await updateSyncBadgeUI();

        // Cargar mapa de IDs temporales -> reales
        const idMapList = await idbGetAll(STORE_IDMAP);
        const idMapObj = {};
        idMapList.forEach(m => { idMapObj[String(m.tempId)] = m.realId; });

        let syncedCount = 0;
        let networkFailed = false;

        // Ordenar por id ascendente (FIFO)
        queue.sort((a, b) => a.id - b.id);

        for (const item of queue) {
            try {
                const targetUrl = await resolveTempIdsInUrl(item.url, idMapObj);
                const targetBody = resolveTempIdsInBody(item.body, idMapObj);

                const fetchOpts = {
                    method: item.method,
                    headers: item.headers || {}
                };
                if (targetBody !== null && targetBody !== undefined && item.method !== 'GET' && item.method !== 'HEAD') {
                    fetchOpts.body = targetBody;
                }

                const res = await origFetch(targetUrl, fetchOpts);
                if (res.ok) {
                    if (item.tempId != null) {
                        try {
                            const cloned = res.clone();
                            const data = await cloned.json();
                            if (data && data.id != null) {
                                idMapObj[String(item.tempId)] = data.id;
                                await idbPut(STORE_IDMAP, { tempId: item.tempId, realId: data.id });
                            }
                        } catch (e) {}
                    }
                    await idbDelete(STORE_QUEUE, item.id);
                    syncedCount++;
                } else if (res.status >= 400 && res.status < 500) {
                    console.warn('[OfflineSync] Error 4xx descartando item:', item.url, res.status);
                    await idbDelete(STORE_QUEUE, item.id);
                } else {
                    // Error 5xx del servidor: reintentar más tarde
                    networkFailed = true;
                    break;
                }
            } catch (err) {
                console.warn('[OfflineSync] Error de red durante sincronización:', err);
                networkFailed = true;
                break;
            }
        }

        isSyncing = false;

        if (syncedCount > 0) {
            // Refrescar caché de agenda y clientes desde el servidor
            await prefetchCriticalData();
            if (window.adminFullCalendar && typeof window.adminFullCalendar.refetchEvents === 'function') {
                window.adminFullCalendar.refetchEvents();
            }
            if (!silent) {
                showOfflineToast(`✅ ${syncedCount} cambio(s) sincronizado(s) con el servidor`, 'success');
            }
        } else if (networkFailed && !silent) {
            showOfflineToast('⚠️ No se pudo completar la sincronización. Se reintentará automáticamente.', 'warning');
        }

        await updateSyncBadgeUI();
    };

    // ---------------------------------------------------------
    // 6. INTERCEPTOR GLOBAL DE FETCH PARA /api/*
    // ---------------------------------------------------------
    window.fetch = async function (input, init) {
        const rawUrl = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
        const method = ((init && init.method) || (input && input.method) || 'GET').toUpperCase();

        let parsedUrl;
        try {
            parsedUrl = new URL(rawUrl, window.location.origin);
        } catch (e) {
            return origFetch(input, init);
        }

        // Solo interceptar llamadas a nuestra API (/api/...)
        if (parsedUrl.origin !== window.location.origin || !parsedUrl.pathname.startsWith('/api/')) {
            return origFetch(input, init);
        }

        const cacheKey = parsedUrl.pathname + parsedUrl.search;

        // Excluir autenticación y subidas binarias FormData
        if (
            parsedUrl.pathname.startsWith('/api/auth/') ||
            parsedUrl.pathname === '/api/seguridad/verificar-pin-maestro' ||
            (init && init.body instanceof FormData)
        ) {
            return origFetch(input, init);
        }

        // A. PETICIONES GET -> Network-First + IndexedDB Cache + Overlay Offline
        if (method === 'GET') {
            if (navigator.onLine) {
                try {
                    const res = await origFetch(input, init);
                    if (res.ok) {
                        const ct = res.headers.get('content-type') || '';
                        if (ct.includes('application/json')) {
                            const cloned = res.clone();
                            try {
                                const jsonData = await cloned.json();
                                await idbPut(STORE_CACHE, { key: cacheKey, data: jsonData, updatedAt: Date.now() });

                                if (cacheKey === '/api/citas' || cacheKey === '/api/clientes') {
                                    const overlaid = await applyOfflineOverlay(cacheKey, jsonData);
                                    return new Response(JSON.stringify(overlaid), {
                                        status: res.status,
                                        statusText: res.statusText,
                                        headers: { 'Content-Type': 'application/json' }
                                    });
                                }
                            } catch (e) {}
                        }
                    }
                    return res;
                } catch (networkErr) {
                    // Fallback a caché local si la red falló
                }
            }

            // Modo offline o fallo de red: servir desde IndexedDB
            try {
                const cached = await idbGet(STORE_CACHE, cacheKey);
                let data = cached ? cached.data : null;
                if (data === null) {
                    const isList = ['/api/citas', '/api/clientes', '/api/socias', '/api/pos/cortes', '/api/seguridad/usuarios'].includes(parsedUrl.pathname);
                    data = isList ? [] : {};
                }
                if (cacheKey === '/api/citas' || cacheKey === '/api/clientes') {
                    data = await applyOfflineOverlay(cacheKey, data);
                }
                return new Response(JSON.stringify(data), {
                    status: 200,
                    headers: {
                        'Content-Type': 'application/json',
                        'X-Offline-Cache': 'true'
                    }
                });
            } catch (e) {
                return origFetch(input, init);
            }
        }

        // B. PETICIONES DE ESCRITURA (POST, PUT, DELETE) -> Red o Cola Offline
        const headersObj = {};
        if (init && init.headers) {
            if (init.headers instanceof Headers) {
                init.headers.forEach((v, k) => { headersObj[k] = v; });
            } else if (typeof init.headers === 'object') {
                Object.assign(headersObj, init.headers);
            }
        }
        const bodyStr = (init && typeof init.body === 'string') ? init.body : null;

        if (navigator.onLine) {
            try {
                const res = await origFetch(input, init);
                return res;
            } catch (networkErr) {
                // La conexión cayó justo al enviar -> guardar en cola offline
                return await enqueueOfflineMutation(cacheKey, method, headersObj, bodyStr);
            }
        } else {
            return await enqueueOfflineMutation(cacheKey, method, headersObj, bodyStr);
        }
    };

    // ---------------------------------------------------------
    // 7. PRE-CARGA INICIAL Y EVENTOS DE CONEXIÓN
    // ---------------------------------------------------------
    async function prefetchCriticalData() {
        if (!navigator.onLine) return;
        const endpoints = [
            '/api/citas',
            '/api/socias',
            '/api/clientes',
            '/api/pos/caja-fuerte',
            '/api/pos/tesoreria-datos',
            '/api/pos/cortes'
        ];
        await Promise.allSettled(
            endpoints.map(ep =>
                origFetch(ep)
                    .then(r => (r.ok ? r.json() : null))
                    .then(data => {
                        if (data !== null) {
                            return idbPut(STORE_CACHE, { key: ep, data: data, updatedAt: Date.now() });
                        }
                    })
                    .catch(() => {})
            )
        );
    }

    window.addEventListener('online', () => {
        updateSyncBadgeUI();
        showOfflineToast('🌐 Conexión recuperada. Sincronizando cambios...', 'info');
        window.syncOfflineQueue(false);
    });

    window.addEventListener('offline', () => {
        updateSyncBadgeUI();
        showOfflineToast('📡 Sin conexión a internet. Modo Offline activado.', 'warning');
    });

    document.addEventListener('DOMContentLoaded', async () => {
        await updateSyncBadgeUI();
        if (navigator.onLine) {
            await window.syncOfflineQueue(true);
            await prefetchCriticalData();
        }
    });

    // Reintento periódico cada 30s si hay conexión y cola pendiente
    setInterval(() => {
        if (navigator.onLine && !isSyncing) {
            window.syncOfflineQueue(true);
        }
    }, 30000);
})();
