const state = {
    words: [],
    activeCardId: null,
    filter: 'all',
    searchQuery: '',
    reviewCard: null,
    reviewDueNow: false,
    practiceAll: false,
    stats: null
};

const $ = (sel) => document.querySelector(sel);
const $$ = (sel) => Array.from(document.querySelectorAll(sel));

async function api(url, opts = {}) {
    const res = await fetch(url, {
        headers: { 'Content-Type': 'application/json', ...(opts.headers || {}) },
        ...opts
    });
    if (res.status === 204) return null;
    const text = await res.text();
    const data = text ? JSON.parse(text) : null;
    if (!res.ok) {
        throw new Error(data?.message || data?.detail || data?.error || `Ошибка ${res.status}`);
    }
    return data;
}

function escapeHtml(str) {
    if (!str) return '';
    return str.replace(/[&<>"']/g, (c) => ({
        '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
    }[c]));
}

function highlightWord(sentence, headword) {
    const safe = escapeHtml(sentence);
    if (!headword) return safe;
    const root = headword.split(' ')[0].replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    if (root.length < 2) return safe;
    const re = new RegExp(`\\b(${root}\\w*)\\b`, 'gi');
    return safe.replace(re, '<mark>$1</mark>');
}

function playAudio(url, fallbackText) {
    if (url) {
        const audio = new Audio(url);
        audio.play().catch(() => speakFallback(fallbackText));
    } else {
        speakFallback(fallbackText);
    }
}

function speakFallback(text) {
    if ('speechSynthesis' in window && text) {
        window.speechSynthesis.cancel();
        const u = new SpeechSynthesisUtterance(text);
        u.lang = 'en-US';
        window.speechSynthesis.speak(u);
    }
}

const THEME_KEY = 'lexicard-theme';
const THEME_COLORS = { dark: '#0d1320', light: '#f6f7f9' };

function currentTheme() {
    return document.documentElement.getAttribute('data-theme') === 'light' ? 'light' : 'dark';
}

function applyTheme(theme) {
    const root = document.documentElement;
    if (theme === 'light') {
        root.setAttribute('data-theme', 'light');
    } else {
        root.removeAttribute('data-theme');
    }

    const nextLabel = theme === 'light' ? 'Включить тёмную тему' : 'Включить светлую тему';
    const toggle = $('#theme-toggle');
    if (toggle) {
        toggle.setAttribute('aria-label', nextLabel);
        toggle.setAttribute('title', nextLabel);
    }

    const meta = document.querySelector('meta[name="theme-color"]');
    if (meta) meta.setAttribute('content', THEME_COLORS[theme]);
}

function initTheme() {
    applyTheme(currentTheme());
    $('#theme-toggle')?.addEventListener('click', () => {
        const next = currentTheme() === 'light' ? 'dark' : 'light';
        try {
            localStorage.setItem(THEME_KEY, next);
        } catch (e) { /* localStorage is unavailable */ }
        applyTheme(next);
    });
}

function isSentenceText(text) {
    if (!text) return false;
    const trimmed = text.trim();
    const tokens = trimmed.split(/\s+/);
    if (tokens.length >= 7) return true;
    return tokens.length >= 4 && /[.!?]["']?$/.test(trimmed);
}

function ratingLabel(r) {
    if (r === 'GOOD') return 'Хорошо';
    if (r === 'SO_SO') return 'Так себе';
    if (r === 'FORGOT') return 'Забыл';
    return 'Новое';
}

function formatNextReview(iso) {
    if (!iso) return 'Сейчас';
    const diffMin = Math.round((new Date(iso).getTime() - Date.now()) / 60000);
    if (diffMin <= 0) return 'Пора повторить';
    if (diffMin < 60) return `Через ${diffMin} мин`;
    const hours = Math.round(diffMin / 60);
    if (hours < 24) return `Через ${hours} ч`;
    return `Через ${Math.round(hours / 24)} дн`;
}

function renderContextExample(example, {
    cardId,
    kind,
    referenceId,
    exampleIndex = 0,
    headword = null,
    translation = null,
    translationSource = null
}) {
    const text = typeof example === 'string' ? example : example?.text;
    if (!text) return '';
    const russian = typeof example === 'object' ? example.translation : translation;
    const source = typeof example === 'object' ? example.translationSource : translationSource;
    return `
        <div class="example-wrap">
            <div class="example-line">
                <span class="example-text">${headword ? highlightWord(text, headword) : escapeHtml(text)}</span>
                <button type="button" class="example-translate-btn"
                        data-example-kind="${kind}" data-example-ref="${referenceId}"
                        data-example-index="${exampleIndex}" data-word-id="${cardId}"
                        aria-expanded="false" aria-label="Показать русский перевод" title="Показать русский перевод">RU</button>
            </div>
            <div class="example-translation hidden" ${source ? `data-translation-source="${escapeHtml(source)}"` : ''}>${escapeHtml(russian || '')}</div>
        </div>
    `;
}

function renderSenseLexicalChips(title, items, className) {
    if (!items?.length) return '';
    return `
        <div class="sense-lexical-row ${className}">
            <span class="sense-lexical-title">${title}</span>
            <span class="chip-row">
                ${items.map((item) => `<button type="button" class="chip chip-xs" data-quick-add="${escapeHtml(item)}">${escapeHtml(item)}</button>`).join('')}
            </span>
        </div>
    `;
}

function renderFullCard(card, { mode = 'library' } = {}) {
    const allSenses = card.senses || [];
    const familyRelations = (card.relations || []).filter((r) => r.relationType !== 'EXTRACTED');
    const extractedRelations = (card.relations || []).filter((r) => r.relationType === 'EXTRACTED');
    const sentenceCard = isSentenceText(card.originalInput || card.headword);
    // For an imported sentence the Russian translation is an example, not a meaning.
    // When the extracted word already carries that example, do not show the sentence twice.
    const senses = sentenceCard && extractedRelations.length
            ? allSenses.filter((s) => s.source !== 'Yandex')
            : allSenses;
    const initialCount = 4;
    const hasMore = senses.length > initialCount;

    const sensesHtml = senses.map((s, idx) => `
        <div class="sense-item ${idx >= initialCount ? 'extra-sense hidden' : ''}">
            <div class="sense-top">
                <span class="sense-num">${idx + 1}.</span>
                ${s.partOfSpeech ? `<span class="pos-tag">${escapeHtml(s.partOfSpeech)}</span>` : ''}
                ${s.grammarInfo ? `<span class="gram-tag">${escapeHtml(s.grammarInfo)}</span>` : ''}
                ${s.cefrLevel ? `<span class="cefr cefr-${escapeHtml(s.cefrLevel)}">${escapeHtml(s.cefrLevel)}</span>` : ''}
                <span class="src-tag">${escapeHtml(s.source)}</span>
            </div>
            ${!(s.source === 'Yandex' && isSentenceText(card.originalInput || card.headword)) ? `
                <div class="sense-def">${escapeHtml(s.definition)}</div>
            ` : ''}
            ${renderSenseLexicalChips('Синонимы значения', s.synonyms, 'sense-synonyms')}
            ${renderSenseLexicalChips('Антонимы значения', s.antonyms, 'sense-antonyms')}
            ${(s.examples && s.examples.length) ? `
                <ul class="examples-list">
                    ${s.examples.map((ex, exIdx) => `<li>${renderContextExample(ex, {
                        cardId: card.id, kind: 'sense', referenceId: s.id, exampleIndex: exIdx, headword: card.headword
                    })}</li>`).join('')}
                </ul>
            ` : ''}
        </div>
    `).join('');

    const familyHtml = familyRelations.length ? `
        <div class="ctx-block">
            <div class="ctx-title">Связанные слова (Word Family)</div>
            <div class="family-list">
                ${familyRelations.map((r) => `
                    <div class="family-item">
                        <div class="family-head">
                            <button type="button" class="family-word-btn" data-open-word="${escapeHtml(r.relatedWord)}" data-card-id="${r.existingCardId || ''}">
                                ${escapeHtml(r.relatedWord)} ${r.existingCardId ? '✓' : '+'}
                            </button>
                            ${r.partOfSpeech ? `<span class="pos-tag">${escapeHtml(r.partOfSpeech)}</span>` : ''}
                        </div>
                        ${r.shortDefinition ? `<div class="family-def">${escapeHtml(r.shortDefinition)}</div>` : ''}
                        ${r.example ? `<div class="family-ex">${renderContextExample(r.example, {
                            cardId: card.id, kind: 'relation', referenceId: r.id, translation: r.exampleTranslation
                        })}</div>` : ''}
                    </div>
                `).join('')}
            </div>
        </div>
    ` : '';

    const extractedHtml = extractedRelations.length ? `
        <div class="ctx-block extracted-block">
            <div class="ctx-title">Сложное слово / выражение из контекста</div>
            <div class="family-list">
                ${extractedRelations.map((r) => `
                    <div class="family-item">
                        <button type="button" class="family-word-btn" data-open-word="${escapeHtml(r.relatedWord)}" data-card-id="${r.existingCardId || ''}">
                            ${escapeHtml(r.relatedWord)} ${r.existingCardId ? '✓' : '+'}
                        </button>
                        ${r.shortDefinition ? `<div class="family-def">${escapeHtml(r.shortDefinition)}</div>` : ''}
                        ${r.example ? `<div class="family-ex">${renderContextExample(r.example, {
                            cardId: card.id, kind: 'relation', referenceId: r.id, translation: r.exampleTranslation
                        })}</div>` : ''}
                    </div>
                `).join('')}
            </div>
        </div>
    ` : '';

    const collocsAndSyns = (card.collocations?.length || card.synonyms?.length || card.antonyms?.length) ? `
        <div class="ctx-block">
            ${card.collocations?.length ? `
                <div class="ctx-title">Частые сочетания</div>
                <div class="chip-row" style="margin-bottom:10px">
                    ${card.collocations.map((c) => `<span class="chip">${escapeHtml(c)}</span>`).join('')}
                </div>
            ` : ''}
            ${card.synonyms?.length ? `
                <div class="ctx-title">Синонимы и близкие</div>
                <div class="chip-row lexical-chip-row">
                    ${card.synonyms.map((s) => `<button type="button" class="chip" data-quick-add="${escapeHtml(s)}">${escapeHtml(s)}</button>`).join('')}
                </div>
            ` : ''}
            ${card.antonyms?.length ? `
                <div class="ctx-title antonym-title">Антонимы и противоположные</div>
                <div class="chip-row">
                    ${card.antonyms.map((s) => `<button type="button" class="chip antonym-chip" data-quick-add="${escapeHtml(s)}">${escapeHtml(s)}</button>`).join('')}
                </div>
            ` : ''}
        </div>
    ` : '';

    const idiomsHtml = card.idioms?.length ? `
        <div class="ctx-block">
            <div class="ctx-title">Устойчивые выражения</div>
            <div class="family-list">
                ${card.idioms.map((i, idiomIdx) => `
                    <div class="family-item">
                        <button type="button" class="family-word-btn" data-quick-add="${escapeHtml(i.phrase)}">${escapeHtml(i.phrase)}</button>
                        <div class="family-def">${escapeHtml(i.definition)}</div>
                        ${i.example ? `<div class="family-ex">${renderContextExample(i.example, {
                            cardId: card.id, kind: 'idiom', referenceId: idiomIdx, translation: i.exampleTranslation
                        })}</div>` : ''}
                    </div>
                `).join('')}
            </div>
        </div>
    ` : '';

    const normalizedFromDifferent = card.originalInput &&
        card.originalInput.trim().toLowerCase() !== card.headword.toLowerCase();

    return `
        <article class="dict-card" data-card-id="${card.id}">
            <div class="dict-header">
                <div>
                    <div class="headword-row">
                        <h2 class="headword">${escapeHtml(card.headword)}</h2>
                        ${card.cefrLevel ? `<span class="cefr cefr-${escapeHtml(card.cefrLevel)}">${escapeHtml(card.cefrLevel)}</span>` : ''}
                        ${normalizedFromDifferent ? `<span class="lemma-note">из «${escapeHtml(card.originalInput)}»</span>` : ''}
                    </div>
                    <div class="phonetics-row">
                        <button type="button" class="audio-btn" data-audio="${escapeHtml(card.audioUkUrl || '')}" data-speak="${escapeHtml(card.headword)}">
                            🔊 UK ${card.ipaUk ? `<span class="ipa">${escapeHtml(card.ipaUk)}</span>` : ''}
                        </button>
                        <button type="button" class="audio-btn" data-audio="${escapeHtml(card.audioUsUrl || '')}" data-speak="${escapeHtml(card.headword)}">
                            🔊 US ${card.ipaUs ? `<span class="ipa">${escapeHtml(card.ipaUs)}</span>` : ''}
                        </button>
                    </div>
                </div>
                <div class="meta-badges">
                    <span class="status-pill status-${card.lastRating || 'NEW'}">${ratingLabel(card.lastRating)}</span>
                    ${card.enrichmentStatus && card.enrichmentStatus !== 'DONE' ? `
                        <span class="src-tag enrichment-badge enrichment-${escapeHtml(card.enrichmentStatus)}">
                            ${card.enrichmentStatus === 'FAILED' ? 'Обогащение не завершено' : 'Дополняется в фоне'}
                        </span>
                    ` : ''}
                    ${(card.sources || []).map((s) => `<span class="src-tag">${escapeHtml(s)}</span>`).join('')}
                </div>
            </div>

            ${card.enrichmentStatus && card.enrichmentStatus !== 'DONE' ? `
                <div class="enrichment-note enrichment-note-${escapeHtml(card.enrichmentStatus)}">
                    ${card.enrichmentStatus === 'FAILED'
                        ? `Не удалось завершить обогащение${card.enrichmentError ? `: ${escapeHtml(card.enrichmentError)}` : ''}. Нажмите «Повторить обогащение» ниже.`
                        : 'Дополняем определения, синонимы, антонимы и переводы примеров в фоне. Карточкой уже можно пользоваться.'}
                </div>
            ` : ''}

            <div class="senses-list">
                ${sensesHtml}
            </div>
            ${hasMore ? `<button type="button" class="btn btn-ghost btn-sm toggle-senses" style="margin-top:8px">Показать ещё ${senses.length - initialCount} знач.</button>` : ''}

            ${(familyHtml || extractedHtml || collocsAndSyns || idiomsHtml) ? `
                <div class="context-grid">
                    ${extractedHtml}
                    ${familyHtml}
                    ${collocsAndSyns}
                    ${idiomsHtml}
                </div>
            ` : ''}

            ${mode === 'library' ? `
                <form class="note-row" data-note-form="${card.id}">
                    <input type="text" value="${escapeHtml(card.note || '')}" placeholder="Личная заметка или перевод-подсказка...">
                    <button type="submit" class="btn btn-ghost btn-sm">Сохранить заметку</button>
                </form>
                <div class="card-footer">
                    <span>Повторений: ${card.reviewCount} · Ошибок: ${card.forgotCount} · ${formatNextReview(card.nextReviewAt)}</span>
                    <div style="display:flex; gap:8px;">
                        ${card.enrichmentStatus === 'FAILED' ? `<button type="button" class="btn btn-ghost btn-sm" data-enrich-id="${card.id}">Повторить обогащение</button>` : ''}
                        <button type="button" class="btn btn-ghost btn-sm" data-refresh-id="${card.id}">Обновить</button>
                        <button type="button" class="btn btn-danger btn-sm" data-delete-id="${card.id}">Удалить</button>
                    </div>
                </div>
            ` : `
                ${card.note ? `<div class="feedback" style="margin-top:12px">Заметка: ${escapeHtml(card.note)}</div>` : ''}
            `}
        </article>
    `;
}

async function toggleExampleTranslation(btn) {
    const wrap = btn.closest('.example-wrap');
    const translationEl = wrap?.querySelector('.example-translation');
    if (!translationEl) return;

    if (!translationEl.textContent.trim()) {
        const payload = { exampleIndex: Number(btn.dataset.exampleIndex || 0) };
        if (btn.dataset.exampleKind === 'sense') payload.senseId = Number(btn.dataset.exampleRef);
        if (btn.dataset.exampleKind === 'relation') {
            payload.relationId = Number(btn.dataset.exampleRef);
            delete payload.exampleIndex;
        }
        if (btn.dataset.exampleKind === 'idiom') {
            payload.idiomIndex = Number(btn.dataset.exampleRef);
            delete payload.exampleIndex;
        }

        btn.disabled = true;
        btn.textContent = '…';
        try {
            const translated = await api(`/api/words/${btn.dataset.wordId}/example-translation`, {
                method: 'POST',
                body: JSON.stringify(payload)
            });
            translationEl.textContent = translated.translation;
            translationEl.dataset.translationSource = translated.translationSource || '';
        } catch (err) {
            showFeedback(err.message, 'err');
            btn.disabled = false;
            btn.textContent = 'RU';
            return;
        }
        btn.disabled = false;
        btn.textContent = 'RU';
    }

    const willShow = translationEl.classList.contains('hidden');
    translationEl.classList.toggle('hidden', !willShow);
    btn.setAttribute('aria-expanded', String(willShow));
    const label = willShow ? 'Скрыть русский перевод' : 'Показать русский перевод';
    btn.setAttribute('aria-label', label);
    btn.setAttribute('title', label);
}

function bindCardEvents(container) {
    container.querySelectorAll('.audio-btn').forEach((btn) => {
        btn.addEventListener('click', () => playAudio(btn.dataset.audio, btn.dataset.speak));
    });

    container.querySelectorAll('.example-translate-btn').forEach((btn) => {
        btn.addEventListener('click', () => toggleExampleTranslation(btn));
    });

    container.querySelectorAll('.toggle-senses').forEach((btn) => {
        btn.addEventListener('click', () => {
            const hidden = container.querySelectorAll('.extra-sense.hidden');
            if (hidden.length) {
                hidden.forEach((el) => el.classList.remove('hidden'));
                btn.textContent = 'Свернуть лишние значения';
            } else {
                container.querySelectorAll('.extra-sense').forEach((el) => el.classList.add('hidden'));
                btn.textContent = 'Показать все значения';
            }
        });
    });

    container.querySelectorAll('[data-open-word]').forEach((btn) => {
        btn.addEventListener('click', async () => {
            const existingId = btn.dataset.cardId;
            if (existingId) {
                switchTab('library');
                state.activeCardId = Number(existingId);
                renderLibrary();
                return;
            }
            await addWordFlow(btn.dataset.openWord, false);
        });
    });

    container.querySelectorAll('[data-quick-add]').forEach((btn) => {
        btn.addEventListener('click', () => addWordFlow(btn.dataset.quickAdd, false));
    });

    container.querySelectorAll('[data-note-form]').forEach((form) => {
        form.addEventListener('submit', async (e) => {
            e.preventDefault();
            const id = Number(form.dataset.noteForm);
            const note = form.querySelector('input').value;
            const updated = await api(`/api/words/${id}/note`, {
                method: 'PATCH',
                body: JSON.stringify({ note })
            });
            replaceWordInState(updated);
            showFeedback('Заметка сохранена', 'ok');
        });
    });

    container.querySelectorAll('[data-enrich-id]').forEach((btn) => {
        btn.addEventListener('click', async () => {
            btn.disabled = true;
            try {
                const updated = await api(`/api/words/${btn.dataset.enrichId}/enrich`, { method: 'POST' });
                replaceWordInState(updated);
                renderLibrary();
                showFeedback('Обогащение поставлено в очередь', 'ok');
            } catch (err) {
                showFeedback(err.message, 'err');
                btn.disabled = false;
            }
        });
    });

    container.querySelectorAll('[data-refresh-id]').forEach((btn) => {
        btn.addEventListener('click', async () => {
            btn.disabled = true;
            btn.textContent = 'Обновляю...';
            try {
                const updated = await api(`/api/words/${btn.dataset.refreshId}/refresh`, { method: 'POST' });
                replaceWordInState(updated);
                renderLibrary();
                showFeedback(updated.enrichmentStatus === 'DONE'
                    ? 'Карточка обновлена из словарей'
                    : 'Карточка обновлена; переводы и связи дополняются в фоне', 'ok');
            } catch (err) {
                showFeedback(err.message, 'err');
            } finally {
                btn.disabled = false;
                btn.textContent = 'Обновить';
            }
        });
    });

    container.querySelectorAll('[data-delete-id]').forEach((btn) => {
        btn.addEventListener('click', async () => {
            const id = Number(btn.dataset.deleteId);
            await api(`/api/words/${id}`, { method: 'DELETE' });
            state.words = state.words.filter((w) => w.id !== id);
            if (state.activeCardId === id) {
                state.activeCardId = state.words[0]?.id || null;
            }
            await refreshStats();
            renderLibrary();
            showFeedback('Карточка удалена', 'ok');
        });
    });
}

function replaceWordInState(card) {
    const idx = state.words.findIndex((w) => w.id === card.id);
    if (idx >= 0) state.words[idx] = card;
    else state.words.unshift(card);
}

function filteredWords() {
    const now = Date.now();
    const q = state.searchQuery.trim().toLowerCase();
    return state.words.filter((w) => {
        if (state.filter === 'due' && new Date(w.nextReviewAt).getTime() > now) return false;
        if (state.filter === 'weak' && w.lastRating !== 'FORGOT' && w.lastRating !== 'SO_SO') return false;
        if (state.filter === 'good' && w.lastRating !== 'GOOD') return false;
        if (!q) return true;
        return w.headword.toLowerCase().includes(q)
            || (w.note && w.note.toLowerCase().includes(q))
            || (w.senses || []).some((s) => s.definition.toLowerCase().includes(q));
    });
}

function renderLibrary() {
    const activeWrap = $('#active-card-container');
    const activeCard = state.words.find((w) => w.id === state.activeCardId) || state.words[0] || null;
    if (activeCard) {
        state.activeCardId = activeCard.id;
        activeWrap.classList.remove('hidden');
        activeWrap.innerHTML = renderFullCard(activeCard, { mode: 'library' });
        bindCardEvents(activeWrap);
    } else {
        activeWrap.classList.add('hidden');
        activeWrap.innerHTML = '';
    }

    const list = filteredWords();
    const grid = $('#word-list');
    const empty = $('#library-empty');
    if (state.words.length === 0) {
        grid.innerHTML = '';
        empty.classList.remove('hidden');
        return;
    }
    empty.classList.add('hidden');

    if (list.length === 0) {
        grid.innerHTML = '<div class="empty-state" style="grid-column:1/-1">По фильтру ничего не найдено</div>';
        return;
    }

    grid.innerHTML = list.map((w) => {
        const top = w.senses?.[0];
        const ex = top?.examples?.[0]?.text || '';
        return `
            <div class="mini-card ${w.id === state.activeCardId ? 'selected' : ''}" data-select-id="${w.id}">
                <div class="mini-top">
                    <span class="mini-word">${escapeHtml(w.headword)}</span>
                    <span class="status-pill status-${w.lastRating || 'NEW'}">${ratingLabel(w.lastRating)}</span>
                </div>
                ${top && !(top.source === 'Yandex' && isSentenceText(w.originalInput || w.headword)) ? `<div class="mini-def">${escapeHtml(top.definition)}</div>` : ''}
                ${ex ? `<div class="mini-ex">«${escapeHtml(ex)}»</div>` : ''}
                <div class="mini-meta">
                    <span>${w.cefrLevel || '—'} · ${w.senses?.length || 0} знач.</span>
                    <span>${formatNextReview(w.nextReviewAt)}</span>
                </div>
            </div>
        `;
    }).join('');

    grid.querySelectorAll('[data-select-id]').forEach((el) => {
        el.addEventListener('click', () => {
            state.activeCardId = Number(el.dataset.selectId);
            renderLibrary();
            activeWrap.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
        });
    });
}

function showFeedback(message, type = 'info') {
    const fb = $('#add-feedback');
    if (!message) {
        fb.classList.add('hidden');
        return;
    }
    fb.className = `feedback ${type}`;
    fb.textContent = message;
    fb.classList.remove('hidden');
}

function showSuggestions(originalQuery, suggestions) {
    const box = $('#suggestions-box');
    if (!suggestions || !suggestions.length) {
        box.innerHTML = `
            <div class="suggestions-title">Не удалось найти точный вариант в словарях.</div>
            <button type="button" class="btn btn-ghost btn-sm" id="force-add-btn">Сохранить «${escapeHtml(originalQuery)}» как свою карточку</button>
        `;
    } else {
        box.innerHTML = `
            <div class="suggestions-title">Выберите похожий вариант для замены и добавления:</div>
            <div class="chip-row">
                ${suggestions.map((s) => `<button type="button" class="chip" data-suggest="${escapeHtml(s)}">${escapeHtml(s)}</button>`).join('')}
                <button type="button" class="chip" id="force-add-btn">Всё равно сохранить «${escapeHtml(originalQuery)}»</button>
            </div>
        `;
    }
    box.classList.remove('hidden');

    box.querySelectorAll('[data-suggest]').forEach((btn) => {
        btn.addEventListener('click', () => {
            $('#word-input').value = btn.dataset.suggest;
            addWordFlow(btn.dataset.suggest, false);
        });
    });

    const forceBtn = $('#force-add-btn');
    if (forceBtn) {
        forceBtn.addEventListener('click', () => addWordFlow(originalQuery, true));
    }
}

async function addWordFlow(query, force) {
    const btn = $('#add-btn');
    const suggestionsBox = $('#suggestions-box');
    suggestionsBox.classList.add('hidden');
    btn.disabled = true;
    btn.querySelector('.btn-label').textContent = 'Ищу в словарях...';
    showFeedback('Ищу в Cambridge, Oxford, Wiktionary и собираю связи...', 'info');

    try {
        const res = await api('/api/words', {
            method: 'POST',
            body: JSON.stringify({ query, force })
        });

        if (res.card) {
            replaceWordInState(res.card);
            state.activeCardId = res.card.id;
            $('#word-input').value = '';
            await refreshStats();
            switchTab('library');
            renderLibrary();
            showFeedback(res.message, res.alreadyExists ? 'info' : 'ok');
        } else {
            showFeedback(res.message, 'warn');
            showSuggestions(query, res.suggestions || []);
        }
    } catch (err) {
        showFeedback(err.message, 'err');
    } finally {
        btn.disabled = false;
        btn.querySelector('.btn-label').textContent = 'Найти и добавить';
    }
}

async function refreshStats() {
    state.stats = await api('/api/stats');
    $('#stat-total').textContent = state.stats.total;
    $('#stat-due').textContent = state.stats.dueNow;
    renderStatsStrip();
}

function renderStatsStrip() {
    const s = state.stats;
    if (!s) return;
    $('#review-stats').innerHTML = `
        <div class="stat-box"><div class="stat-val">${s.dueNow}</div><div class="stat-lbl">К повторению</div></div>
        <div class="stat-box"><div class="stat-val" style="color:var(--forgot)">${s.forgotCount}</div><div class="stat-lbl">Забыл</div></div>
        <div class="stat-box"><div class="stat-val" style="color:var(--soso)">${s.soSoCount}</div><div class="stat-lbl">Так себе</div></div>
        <div class="stat-box"><div class="stat-val" style="color:var(--good)">${s.goodCount}</div><div class="stat-lbl">Хорошо</div></div>
    `;
}

async function loadNextReview(excludeId = null) {
    const params = new URLSearchParams();
    if (excludeId) params.set('excludeId', excludeId);
    if (state.practiceAll) params.set('practiceAll', 'true');
    const res = await api(`/api/review/next?${params.toString()}`);
    state.reviewCard = res.card;
    state.reviewDueNow = res.dueNow;
    renderReviewStage(res);
}

function renderReviewStage(res) {
    const stage = $('#review-stage');
    if (res.totalCount === 0) {
        stage.innerHTML = `<div class="empty-state">Словарь пока пуст. Добавьте слова во вкладке «Словарь», чтобы начать повторение.</div>`;
        return;
    }

    if (!res.card) {
        stage.innerHTML = `
            <div class="empty-state">
                <h3 style="margin-top:0">На сейчас все слова повторены!</h3>
                <p>Забытые и слабо выученные слова автоматически вернутся раньше остальных.</p>
                <button type="button" class="btn btn-primary" id="practice-all-btn">Повторить ещё раз (начать со сложных)</button>
            </div>
        `;
        $('#practice-all-btn').addEventListener('click', () => {
            state.practiceAll = true;
            loadNextReview();
        });
        return;
    }

    stage.innerHTML = `
        ${renderFullCard(res.card, { mode: 'review' })}
        <div class="review-actions">
            <button type="button" class="rate-btn rate-forgot" data-rate="FORGOT">
                <span>Вообще забыл</span>
                <span class="rate-sub">показывать чаще · 1</span>
            </button>
            <button type="button" class="rate-btn rate-soso" data-rate="SO_SO">
                <span>Так себе</span>
                <span class="rate-sub">повторить скоро · 2</span>
            </button>
            <button type="button" class="rate-btn rate-good" data-rate="GOOD">
                <span>Хорошо</span>
                <span class="rate-sub">реже · 3</span>
            </button>
        </div>
    `;
    bindCardEvents(stage);

    stage.querySelectorAll('[data-rate]').forEach((btn) => {
        btn.addEventListener('click', () => submitRating(res.card.id, btn.dataset.rate));
    });
}

async function submitRating(cardId, rating) {
    const updated = await api(`/api/review/${cardId}`, {
        method: 'POST',
        body: JSON.stringify({ rating })
    });
    replaceWordInState(updated);
    await refreshStats();
    await loadNextReview(cardId);
}

function switchTab(tab) {
    $$('.tab-btn').forEach((b) => b.classList.toggle('active', b.dataset.tab === tab));
    $$('.tab-panel').forEach((p) => p.classList.toggle('active', p.id === `tab-${tab}`));
    if (tab === 'review') {
        state.practiceAll = false;
        loadNextReview();
    }
}

async function reloadBackgroundEnrichment() {
    const active = state.words.find((w) => w.id === state.activeCardId);
    if (!active || !['PENDING', 'PROCESSING'].includes(active.enrichmentStatus)) return;
    try {
        const updated = await api(`/api/words/${active.id}`);
        replaceWordInState(updated);
        if (updated.enrichmentStatus === 'DONE') {
            const words = await api('/api/words');
            state.words = words;
            if (!['INPUT', 'TEXTAREA'].includes(document.activeElement?.tagName)) {
                renderLibrary();
            }
            await refreshStats();
        } else if (updated.enrichmentStatus === 'FAILED'
                && !['INPUT', 'TEXTAREA'].includes(document.activeElement?.tagName)) {
            renderLibrary();
        }
    } catch (e) {
        // Background refresh must never interrupt reading or review.
    }
}

async function init() {
    initTheme();

    $$('.tab-btn').forEach((btn) => {
        btn.addEventListener('click', () => switchTab(btn.dataset.tab));
    });

    $('#add-form').addEventListener('submit', (e) => {
        e.preventDefault();
        const q = $('#word-input').value.trim();
        if (q) addWordFlow(q, false);
    });

    $('#filter-input').addEventListener('input', (e) => {
        state.searchQuery = e.target.value;
        renderLibrary();
    });

    $('#filter-pills').addEventListener('click', (e) => {
        const btn = e.target.closest('.pill');
        if (!btn) return;
        $$('#filter-pills .pill').forEach((p) => p.classList.remove('active'));
        btn.classList.add('active');
        state.filter = btn.dataset.filter;
        renderLibrary();
    });

    document.addEventListener('keydown', (e) => {
        if (!$('#tab-review').classList.contains('active') || !state.reviewCard) return;
        if (['INPUT', 'TEXTAREA'].includes(document.activeElement?.tagName)) return;
        if (e.key === '1') submitRating(state.reviewCard.id, 'FORGOT');
        if (e.key === '2') submitRating(state.reviewCard.id, 'SO_SO');
        if (e.key === '3') submitRating(state.reviewCard.id, 'GOOD');
    });

    const [words] = await Promise.all([api('/api/words'), refreshStats()]);
    state.words = words;
    state.activeCardId = words[0]?.id || null;
    renderLibrary();
    window.setInterval(reloadBackgroundEnrichment, 5000);
}

init().catch((err) => showFeedback(err.message, 'err'));
