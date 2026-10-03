// ==UserScript==
// @name         PW Subject Navigation Buttons v5.2
// @match        https://www.pw.live/*
// @run-at       document-idle
// @grant        none
// ==/UserScript==

// ============================================
// �� PW SUBJECT NAVIGATION BUTTONS v5.2
// + Floating ⚙️ control dialog (bottom right)
// + Live URL / container / percentage detection
// + Long-press a subject button to hide/show the ⚙️ icon
// + Copy / save the script with your settings baked in
// + Robust first-load button placement
// Paste in console on ANY page (or use as userscript for auto-load)
// ============================================

(function PWSubjectButtons() {

    // ===== CLEAN PREVIOUS INSTANCE (safe re-paste) =====
    if (window.__PWNav && typeof window.__PWNav.destroy === 'function') {
        try { window.__PWNav.destroy(); } catch (e) {}
    }
    const intervals = [];

    // ===== DEFAULT SETTINGS =====
    const DEFAULT_SETTINGS = /*PW_DEFAULTS_START*/{
        subjects: {
            'Physical Chemistry': {
                portraitContainer: 3,
                landscapeContainer: 4,
                portraitPercentage: 59,
                landscapePercentage: 59,
                url: 'https://www.pw.live/study-v2/batches/yakeen-2-0-2027-370259/subjects/Physical_Chemistry_By_Sudhanshu_Kumar_Sir/subject-topics/topics/some-basic-concept-of-chemistry-605185/contents?isNewPpjFlow=true&pageName=ALL_CLASSES&subject=Physical_Chemistry_By_Sudhanshu_Kumar_Sir&batchSubjectId=69ff533ac1dd17ba80db28ec&subjectId=681cb314ae37543a059e2c39&topic=Some_Basic_Concept_of_Chemistry&chapterId=6a3fba54328119a64a0933c6&contentOption=Lectures'
            },
            'Botany': {
                portraitContainer: 3,
                landscapeContainer: 4,
                portraitPercentage: 100,
                landscapePercentage: 100,
                url: 'https://www.pw.live/study-v2/batches/yakeen-2-0-2027-370259/subjects/Botany_By_Rupesh_Chaudhary_Sir/subject-topics/topics/cell---the-unit-of-life-594846/contents?isNewPpjFlow=true&pageName=ALL_CLASSES&subject=Botany_By_Rupesh_Chaudhary_Sir&batchSubjectId=69ff4a9429010e8c43201edd&subjectId=681cb104ae37543a059e2bd6&topic=Cell+Cycle+and+Cell+Division&chapterId=6a3fb815c3d946a0a7a57874&contentOption=Lectures'
            },
            'Zoology': {
                portraitContainer: 3,
                landscapeContainer: 4,
                portraitPercentage: 100,
                landscapePercentage: 100,
                url: 'https://www.pw.live/study-v2/batches/yakeen-2-0-2027-370259/subjects/Zoology_By_Samapti_Sinha_Ma%27am/subject-topics/topics/structural-organization-in-animals-188448/contents?isNewPpjFlow=true&pageName=ALL_CLASSES&subject=Zoology_By_Samapti_Sinha_Ma%27am&batchSubjectId=69ff4f6265464fb2eec82d3e&subjectId=681cb1417d61cac0dde80653&topic=Structural_Organization_in_Animals&chapterId=6a3fb815c3d946a0a7a57893&contentOption=Lectures'
            },
            'Physics': {
                portraitContainer: 3,
                landscapeContainer: 4,
                portraitPercentage: 100,
                landscapePercentage: 100,
                url: 'https://www.pw.live/study-v2/batches/yakeen-2-0-2027-370259/subjects/Physics_by_MR_Sir/subject-topics/topics/basic-maths-and-calculus-743922/contents?isNewPpjFlow=true&pageName=ALL_CLASSES&subject=Physics_by_MR_Sir&batchSubjectId=69ff46fff085a3b6697283be&subjectId=681caf83d7b24e7a2f797d53&topic=Basic_Maths_and_Calculus&chapterId=6a3fb9d3831f99adafc7cda0&contentOption=Lectures'
            }
        }
    }/*PW_DEFAULTS_END*/;

    // ===== LOAD/SAVE SETTINGS =====
    // Build stamp: a script generated from the dialog carries a newer stamp, so its
    // embedded settings win over older saved settings (e.g. on a new browser/device).
    const SETTINGS_BUILD = /*PW_BUILD_START*/0/*PW_BUILD_END*/;

    function cloneDefaults() {
        return JSON.parse(JSON.stringify(DEFAULT_SETTINGS));
    }

    function loadSettings() {
        const defaults = cloneDefaults();
        try {
            const storedBuild = Number(localStorage.getItem('pw_settings_build') || 0);
            if (SETTINGS_BUILD > storedBuild) {
                localStorage.setItem('pw_settings', JSON.stringify(defaults));
                localStorage.setItem('pw_settings_build', String(SETTINGS_BUILD));
                return defaults;
            }
            const saved = localStorage.getItem('pw_settings');
            if (saved) {
                const parsed = JSON.parse(saved);
                Object.keys(defaults.subjects).forEach(key => {
                    if (parsed.subjects && parsed.subjects[key]) {
                        defaults.subjects[key] = { ...defaults.subjects[key], ...parsed.subjects[key] };
                    }
                });
            }
        } catch (e) {}
        return defaults;
    }

    function saveSettings(s) {
        localStorage.setItem('pw_settings', JSON.stringify(s));
        localStorage.setItem('pw_settings_build', String(Date.now()));
    }

    let settings = loadSettings();

    // ===== ⚙️ ICON VISIBILITY (persistent) =====
    function isFabHidden() {
        return localStorage.getItem('pw_fab_hidden') === 'true';
    }

    function setFabHidden(hidden) {
        localStorage.setItem('pw_fab_hidden', hidden ? 'true' : 'false');
        const fab = document.getElementById('pwx-fab');
        if (fab) fab.classList.toggle('pwx-hidden', hidden);
        if (hidden) closePanel();
        const chk = document.getElementById('pwxShowFab');
        if (chk) chk.checked = !hidden;
        showToast(hidden ? '?� ⚙️ icon hidden · long press a subject button to show it' : '👀 ⚙️ icon shown');
    }

    // ===== CHECK ORIENTATION =====
    function isLandscape() {
        try {
            const orientation = screen.orientation.type;
            return orientation === 'landscape' || orientation === 'landscape-primary' || orientation === 'landscape-secondary';
        } catch (e) {
            return window.innerWidth > window.innerHeight;
        }
    }

    // ===== GET SUBJECT SETTINGS =====
    function getSubjectSettings(subjectName) {
        if (!settings.subjects[subjectName]) {
            settings.subjects[subjectName] = { ...DEFAULT_SETTINGS.subjects[subjectName] };
        }
        return settings.subjects[subjectName];
    }

    function getTargetContainerIndex(subjectName) {
        const s = getSubjectSettings(subjectName);
        return (isLandscape() ? s.landscapeContainer : s.portraitContainer) - 1;
    }

    function getTargetPercentage(subjectName) {
        const s = getSubjectSettings(subjectName);
        return isLandscape() ? s.landscapePercentage : s.portraitPercentage;
    }

    // ===== FIND SCROLLABLE CONTAINERS (same order as before; own UI excluded) =====
    function findScrollableContainers() {
        const containers = [];
        const allElements = document.querySelectorAll('*');
        allElements.forEach(el => {
            if (el.closest && el.closest('[data-pw-ui]')) return;
            const style = window.getComputedStyle(el);
            if ((style.overflowY === 'scroll' || style.overflowY === 'auto') &&
                el.scrollHeight > el.clientHeight + 5) {
                containers.push(el);
            }
        });
        return containers;
    }

    // ===== SCROLL CONTAINER FOR SUBJECT =====
    // override (optional): { container: 1-based, percentage } used by the Test button
    function scrollForSubject(subjectName, maxAttempts = 30, override) {
        const containerNum = override ? override.container : getTargetContainerIndex(subjectName) + 1;
        const percentage = override ? override.percentage : getTargetPercentage(subjectName);

        let attempts = 0;

        function tryScroll() {
            attempts++;
            const containers = findScrollableContainers();

            if (containers.length === 0) {
                console.log(`⏳ No containers found (attempt ${attempts}/${maxAttempts})`);
                if (attempts < maxAttempts) {
                    setTimeout(tryScroll, 500);
                } else {
                    console.log('❌ No scrollable containers found after max attempts');
                    showToast('❌ No scrollable containers found');
                }
                return;
            }

            const targetContainer = containers[containerNum - 1];

            if (!targetContainer) {
                console.log(`❌ Container #${containerNum} not found! Only ${containers.length} container(s) found.`);
                if (attempts < maxAttempts) {
                    setTimeout(tryScroll, 500);
                } else {
                    showToast(`❌ Container #${containerNum} not found (${containers.length} exist)`);
                }
                return;
            }

            if (targetContainer.scrollHeight <= targetContainer.clientHeight + 10) {
                console.log(`⏳ Container #${containerNum} content not loaded yet (attempt ${attempts}/${maxAttempts})`);
                if (attempts < maxAttempts) {
                    setTimeout(tryScroll, 500);
                } else {
                    console.log(`❌ Container #${containerNum} content not loaded after max attempts`);
                }
                return;
            }

            const targetScroll = (targetContainer.scrollHeight - targetContainer.clientHeight) * (percentage / 100);

            console.log(`📦 Found ${containers.length} container(s)`);
            console.log(`🎯 ${subjectName} → Container #${containerNum} → ${percentage}%`);
            console.log(`   Height: ${targetContainer.scrollHeight}px`);
            console.log(`   Target Scroll: ${Math.round(targetScroll)}px`);

            targetContainer.scrollTo({ top: targetScroll, behavior: 'smooth' });

            setTimeout(() => {
                console.log(`✅ Scrolled ${subjectName} to ${percentage}%!`);
                const newPercentage = Math.round((targetContainer.scrollTop / (targetContainer.scrollHeight - targetContainer.clientHeight)) * 100);
                console.log(`📊 Current: ${targetContainer.scrollTop}px (${newPercentage}%)`);
            }, 500);
        }

        console.log(`📜 Starting scroll for ${subjectName}...`);
        tryScroll();
    }

    // ===== CHECK IF VIDEO PLAYER PAGE =====
    function isVideoPlayerPage() {
        const url = window.location.href;
        const videoIndicators = [
            '/video/', '/player/', '/watch/', 'video-player', 'player-container',
            'video-container', 'embed/', 'youtube.com/embed', 'vimeo.com',
            'contentOption=Videos', 'contentOption=Video', '&contentOption=Videos',
            'lecture=', '/lecture/'
        ];

        for (const indicator of videoIndicators) {
            if (url.includes(indicator)) return true;
        }

        const videoElements = document.querySelectorAll('video, iframe[src*="youtube"], iframe[src*="vimeo"], .video-player, .video-container, [class*="video"], [id*="video"]');
        if (videoElements.length > 0) {
            for (const el of videoElements) {
                if (el.closest && el.closest('[data-pw-ui]')) continue;
                const rect = el.getBoundingClientRect();
                if (rect.width > 200 && rect.height > 100) return true;
            }
        }

        return false;
    }

    // ===== SUBJECT DATA =====
    const subjectList = [
        { name: 'Physical Chemistry', color: '#00d4ff', bg: 'rgba(0, 212, 255, 0.15)', short: 'P.Chem' },
        { name: 'Botany', color: '#00ff66', bg: 'rgba(0, 255, 102, 0.15)', short: 'Botany' },
        { name: 'Zoology', color: '#ff6b6b', bg: 'rgba(255, 107, 107, 0.15)', short: 'Zoology' },
        { name: 'Physics', color: '#ffd93d', bg: 'rgba(255, 217, 61, 0.15)', short: 'Physics' }
    ];

    function detectSubjectFromUrl(url) {
        for (const sub of subjectList) {
            if (url.includes(sub.name.replace(' ', '_')) ||
                url.includes(sub.name.replace(' ', '')) ||
                url.includes(sub.name.split(' ')[0])) {
                return sub.name;
            }
        }
        return null;
    }

    // ===== SVG ICONS =====
    const icons = {
        'Physical Chemistry': `<svg viewBox="0 0 50 50" xmlns="http://www.w3.org/2000/svg" style="width:18px;height:18px;">
            <circle cx="25" cy="25" r="22" fill="none" stroke="currentColor" stroke-width="2"/>
            <rect x="18" y="10" width="14" height="18" rx="3" fill="none" stroke="currentColor" stroke-width="2"/>
            <line x1="25" y1="10" x2="25" y2="4" stroke="currentColor" stroke-width="2"/>
            <line x1="18" y1="4" x2="32" y2="4" stroke="currentColor" stroke-width="2"/>
            <polyline points="15,35 22,28 30,32 37,25" fill="none" stroke="currentColor" stroke-width="1.5"/>
            <circle cx="22" cy="28" r="1.5" fill="currentColor"/>
            <circle cx="37" cy="25" r="1.5" fill="currentColor"/>
            <circle cx="25" cy="35" r="3" fill="currentColor" opacity="0.6"/>
        </svg>`,

        'Botany': `<svg viewBox="0 0 50 50" xmlns="http://www.w3.org/2000/svg" style="width:18px;height:18px;">
            <path d="M25 5 C15 15, 10 35, 25 45 C40 35, 35 15, 25 5Z" fill="none" stroke="currentColor" stroke-width="2"/>
            <line x1="25" y1="45" x2="25" y2="48" stroke="currentColor" stroke-width="2"/>
            <path d="M20 18 C25 14, 30 18, 20 25 C25 21, 30 25, 20 32" fill="none" stroke="currentColor" stroke-width="1.5" opacity="0.5"/>
            <path d="M30 18 C25 14, 20 18, 30 25 C25 21, 20 25, 30 32" fill="none" stroke="currentColor" stroke-width="1.5" opacity="0.5"/>
            <ellipse cx="20" cy="15" rx="5" ry="3" fill="none" stroke="currentColor" stroke-width="1.5" transform="rotate(-30 20 15)"/>
            <ellipse cx="30" cy="15" rx="5" ry="3" fill="none" stroke="currentColor" stroke-width="1.5" transform="rotate(30 30 15)"/>
        </svg>`,

        'Zoology': `<svg viewBox="0 0 50 50" xmlns="http://www.w3.org/2000/svg" style="width:18px;height:18px;">
            <ellipse cx="18" cy="28" rx="8" ry="6" fill="none" stroke="currentColor" stroke-width="2"/>
            <ellipse cx="32" cy="28" rx="8" ry="6" fill="none" stroke="currentColor" stroke-width="2"/>
            <ellipse cx="20" cy="38" rx="5" ry="4" fill="none" stroke="currentColor" stroke-width="1.5"/>
            <ellipse cx="30" cy="38" rx="5" ry="4" fill="none" stroke="currentColor" stroke-width="1.5"/>
            <ellipse cx="25" cy="12" rx="12" ry="9" fill="none" stroke="currentColor" stroke-width="2"/>
            <circle cx="21" cy="11" r="2.5" fill="currentColor"/>
            <circle cx="29" cy="11" r="2.5" fill="currentColor"/>
            <circle cx="21" cy="11" r="1" fill="white"/>
            <circle cx="29" cy="11" r="1" fill="white"/>
            <path d="M20 22 C24 20, 26 20, 30 22" fill="none" stroke="currentColor" stroke-width="1.5"/>
        </svg>`,

        'Physics': `<svg viewBox="0 0 50 50" xmlns="http://www.w3.org/2000/svg" style="width:18px;height:18px;">
            <circle cx="25" cy="25" r="12" fill="none" stroke="currentColor" stroke-width="2"/>
            <circle cx="25" cy="25" r="6" fill="none" stroke="currentColor" stroke-width="2"/>
            <rect x="24" y="10" width="2" height="7" fill="currentColor"/>
            <rect x="24" y="33" width="2" height="7" fill="currentColor"/>
            <rect x="14" y="24" width="7" height="2" fill="currentColor"/>
            <rect x="29" y="24" width="7" height="2" fill="currentColor"/>
            <text x="19" y="19" font-size="7" fill="currentColor" font-weight="bold">Σ</text>
            <text x="28" y="19" font-size="7" fill="currentColor" font-weight="bold">π</text>
            <ellipse cx="25" cy="25" rx="16" ry="5" fill="none" stroke="currentColor" stroke-width="1" opacity="0.5" transform="rotate(30 25 25)"/>
            <ellipse cx="25" cy="25" rx="16" ry="5" fill="none" stroke="currentColor" stroke-width="1" opacity="0.5" transform="rotate(-30 25 25)"/>
        </svg>`
    };

    // ===== ORIGINAL SETTINGS PANEL STYLES =====
    const panelStyles = `
        .pw-settings-overlay {
            position: fixed; top: 0; left: 0; width: 100%; height: 100%;
            background: rgba(0,0,0,0.7); z-index: 999999;
            display: flex; align-items: center; justify-content: center;
            backdrop-filter: blur(8px); animation: fadeIn 0.3s ease;
        }
        .pw-settings-panel {
            background: linear-gradient(135deg, #0a0a2e, #1a0033);
            border: 2px solid #00ffff; border-radius: 20px; padding: 30px;
            max-width: 650px; width: 95%; max-height: 90vh; overflow-y: auto;
            box-shadow: 0 0 60px rgba(0,255,255,0.2);
            animation: slideIn 0.4s cubic-bezier(0.68, -0.55, 0.265, 1.55);
        }
        .pw-settings-panel::-webkit-scrollbar { width: 6px; }
        .pw-settings-panel::-webkit-scrollbar-thumb { background: #00ffff; border-radius: 10px; }
        .pw-settings-panel h2 {
            color: #00ffff; text-align: center; font-family: 'Orbitron', sans-serif;
            font-size: 22px; margin-bottom: 20px;
            border-bottom: 2px solid rgba(0,255,255,0.2); padding-bottom: 10px;
        }
        .pw-settings-panel .close-panel {
            float: right; background: #ff0044; color: white; border: none; border-radius: 50%;
            width: 35px; height: 35px; font-size: 18px; cursor: pointer; transition: all 0.3s;
        }
        .pw-settings-panel .close-panel:hover { transform: rotate(90deg) scale(1.1); }
        .pw-subject-setting {
            background: rgba(255,255,255,0.05); border-radius: 12px; padding: 15px;
            margin-bottom: 12px; border: 1px solid rgba(255,255,255,0.08);
        }
        .pw-subject-setting .subject-title {
            color: var(--subject-color); font-size: 14px; font-weight: bold;
            margin-bottom: 10px; display: flex; align-items: center; gap: 8px;
        }
        .pw-setting-row { display: flex; align-items: center; gap: 8px; margin-bottom: 6px; flex-wrap: wrap; }
        .pw-setting-row label { color: #aaa; font-size: 11px; min-width: 50px; font-weight: 600; }
        .pw-setting-row input[type="number"] {
            background: rgba(0,0,0,0.4); border: 1px solid rgba(255,255,255,0.12); color: white;
            padding: 4px 8px; border-radius: 5px; width: 55px; font-size: 12px;
        }
        .pw-setting-row input[type="number"]:focus { border-color: #00ffff; outline: none; }
        .pw-setting-row input[type="text"] {
            background: rgba(0,0,0,0.4); border: 1px solid rgba(255,255,255,0.12); color: white;
            padding: 4px 8px; border-radius: 5px; flex: 1; font-size: 11px; min-width: 150px;
        }
        .pw-setting-row input[type="text"]:focus { border-color: #00ffff; outline: none; }
        .pw-orientation-badge {
            display: inline-block; padding: 1px 8px; border-radius: 12px; font-size: 9px;
            font-weight: bold; background: rgba(0,255,255,0.12); color: #00ffff;
        }
        .pw-save-btn {
            background: linear-gradient(135deg, #00ffff, #0088ff); color: #000; border: none;
            padding: 12px 30px; border-radius: 10px; font-size: 16px; font-weight: bold;
            cursor: pointer; width: 100%; transition: all 0.3s; margin-top: 5px;
        }
        .pw-save-btn:hover { transform: scale(1.02); box-shadow: 0 0 30px rgba(0,255,255,0.3); }
        @keyframes fadeIn { 0% { opacity: 0; } 100% { opacity: 1; } }
        @keyframes slideIn {
            0% { opacity: 0; transform: translateY(30px) scale(0.95); }
            100% { opacity: 1; transform: translateY(0) scale(1); }
        }
        @media (max-width: 480px) {
            .pw-setting-row { flex-direction: column; align-items: stretch; gap: 3px; }
            .pw-setting-row label { min-width: auto; }
            .pw-settings-panel { padding: 15px; }
        }
    `;

    // ===== ORIGINAL SETTINGS PANEL (still available from video-mode Settings button) =====
    function showSettingsPanel() {
        const overlay = document.createElement('div');
        overlay.className = 'pw-settings-overlay';
        overlay.id = 'pwSettingsOverlay';
        overlay.setAttribute('data-pw-ui', '1');

        const panel = document.createElement('div');
        panel.className = 'pw-settings-panel';

        let html = `
            <button class="close-panel" onclick="document.getElementById('pwSettingsOverlay').remove()">✕</button>
            <h2>⚙️ PER SUBJECT SETTINGS</h2>
        `;

        subjectList.forEach(sub => {
            const subSettings = getSubjectSettings(sub.name);
            const k = sub.name.replace(/\s/g, '_');
            html += `
                <div class="pw-subject-setting" style="--subject-color: ${sub.color}">
                    <div class="subject-title"><span style="color:${sub.color}">●</span> ${sub.name}</div>
                    <div class="pw-setting-row">
                        <label>Portrait</label>
                        <input type="number" id="portraitContainer_${k}" value="${subSettings.portraitContainer}" min="1" max="10" style="width:50px;">
                        <span class="pw-orientation-badge">📱 Container</span>
                        <input type="number" id="portraitPercentage_${k}" value="${subSettings.portraitPercentage}" min="1" max="100" style="width:50px;">
                        <span class="pw-orientation-badge">%</span>
                    </div>
                    <div class="pw-setting-row">
                        <label>Landscape</label>
                        <input type="number" id="landscapeContainer_${k}" value="${subSettings.landscapeContainer}" min="1" max="10" style="width:50px;">
                        <span class="pw-orientation-badge">🔄 Container</span>
                        <input type="number" id="landscapePercentage_${k}" value="${subSettings.landscapePercentage}" min="1" max="100" style="width:50px;">
                        <span class="pw-orientation-badge">%</span>
                    </div>
                    <div class="pw-setting-row">
                        <label>URL</label>
                        <input type="text" id="url_${k}" value="${(settings.subjects[sub.name]?.url || '').replace(/"/g, '&quot;')}" placeholder="Subject URL">
                    </div>
                </div>
            `;
        });

        html += `<button class="pw-save-btn" id="pwSaveSettings">💾 SAVE ALL SETTINGS</button>`;

        panel.innerHTML = html;
        overlay.appendChild(panel);
        document.body.appendChild(overlay);

        document.getElementById('pwSaveSettings').addEventListener('click', function () {
            subjectList.forEach(sub => {
                const key = sub.name.replace(/\s/g, '_');
                if (!settings.subjects[sub.name]) {
                    settings.subjects[sub.name] = { ...DEFAULT_SETTINGS.subjects[sub.name] };
                }
                settings.subjects[sub.name].portraitContainer = parseInt(document.getElementById(`portraitContainer_${key}`).value) || 3;
                settings.subjects[sub.name].landscapeContainer = parseInt(document.getElementById(`landscapeContainer_${key}`).value) || 4;
                settings.subjects[sub.name].portraitPercentage = parseInt(document.getElementById(`portraitPercentage_${key}`).value) || 100;
                settings.subjects[sub.name].landscapePercentage = parseInt(document.getElementById(`landscapePercentage_${key}`).value) || 100;
                const urlInput = document.getElementById(`url_${key}`);
                if (urlInput && urlInput.value) settings.subjects[sub.name].url = urlInput.value;
            });

            saveSettings(settings);
            injectButtons();
            document.getElementById('pwSettingsOverlay').remove();

            console.log('✅ Settings saved!');
            subjectList.forEach(sub => {
                const s = settings.subjects[sub.name];
                console.log(`📚 ${sub.name}: Portrait #${s.portraitContainer} ${s.portraitPercentage}% | Landscape #${s.landscapeContainer} ${s.landscapePercentage}%`);
            });
        });

        overlay.addEventListener('click', function (e) {
            if (e.target === this) this.remove();
        });
    }

    // ===== MAIN STYLES (nav buttons) =====
    const NAV_CSS = `
        .pw-subject-nav {
            display: flex; align-items: center; justify-content: center; gap: 6px;
            padding: 4px 12px; background: rgba(255, 255, 255, 0.05); border-radius: 50px;
            border: 1px solid rgba(255, 255, 255, 0.06); backdrop-filter: blur(8px);
            box-shadow: 0 2px 20px rgba(0, 0, 0, 0.2);
            animation: fadeInNav 0.6s cubic-bezier(0.68, -0.55, 0.265, 1.55);
            margin: 0 auto; position: relative; z-index: 100; max-width: 95%; overflow: hidden;
        }
        .pw-subject-nav::-webkit-scrollbar { height: 0; }
        .pw-subject-nav.float-mode {
            position: fixed; top: 6px; left: 50%; transform: translateX(-50%); margin: 0;
            z-index: 99998; background: rgba(0, 0, 0, 0.55); animation: none;
            max-width: 94vw; overflow-x: auto; flex-wrap: nowrap;
        }
        .pw-subject-nav.float-mode::-webkit-scrollbar { height: 0; }
        .pw-subject-nav.video-mode {
            position: fixed; bottom: 20px; left: 50%; transform: translateX(-50%) scale(0.85);
            background: rgba(0, 0, 0, 0.4); border: 1px solid rgba(255, 255, 255, 0.08);
            backdrop-filter: blur(12px); padding: 6px 12px; gap: 4px; border-radius: 50px;
            box-shadow: 0 4px 30px rgba(0, 0, 0, 0.4);
            animation: slideUp 0.5s cubic-bezier(0.68, -0.55, 0.265, 1.55);
            z-index: 99999; opacity: 0.7; transition: all 0.3s ease; margin: 0;
            max-width: 90vw; overflow-x: auto; flex-wrap: nowrap;
        }
        .pw-subject-nav.video-mode::-webkit-scrollbar { height: 0; }
        .pw-subject-nav.video-mode:hover {
            opacity: 1; transform: translateX(-50%) scale(1);
            background: rgba(0, 0, 0, 0.7); border-color: rgba(255, 255, 255, 0.15);
        }
        .pw-subject-nav.video-mode .pw-subject-btn {
            padding: 3px 6px; font-size: 9px; background: rgba(255, 255, 255, 0.05);
            flex-shrink: 0; gap: 3px;
        }
        .pw-subject-nav.video-mode .pw-subject-btn .label { display: none; }
        .pw-subject-nav.video-mode .pw-subject-btn .short { display: inline; font-size: 8px; font-weight: 700; }
        .pw-subject-nav.video-mode .pw-subject-btn .icon-wrap svg { width: 14px; height: 14px; }
        .pw-subject-nav.video-mode .pw-subject-btn .tooltip { display: none; }
        .pw-subject-nav.video-mode .pw-video-minimize-btn {
            background: rgba(255, 255, 255, 0.1); border: none; color: white; border-radius: 50%;
            width: 20px; height: 20px; font-size: 10px; cursor: pointer; display: flex;
            align-items: center; justify-content: center; transition: all 0.3s ease; padding: 0; flex-shrink: 0;
        }
        .pw-subject-nav.video-mode .pw-video-minimize-btn:hover { background: rgba(255, 255, 255, 0.2); transform: scale(1.1); }

        .pw-home-btn, .pw-settings-btn {
            padding: 3px 6px; border-radius: 30px; border: 1.5px solid rgba(255, 255, 255, 0.15);
            background: rgba(255, 255, 255, 0.06); color: #fff; cursor: pointer; font-size: 9px;
            font-weight: 600; transition: all 0.3s cubic-bezier(0.68, -0.55, 0.265, 1.55);
            text-decoration: none; white-space: nowrap;
            font-family: 'Segoe UI', Tahoma, Geneva, Verdana, sans-serif;
            display: flex; align-items: center; gap: 2px; flex-shrink: 0; position: relative; overflow: hidden;
        }
        .pw-home-btn::before, .pw-settings-btn::before {
            content: ''; position: absolute; top: 0; left: 0; right: 0; bottom: 0;
            opacity: 0; transition: opacity 0.3s ease; border-radius: 30px;
        }
        .pw-home-btn::before { background: rgba(255, 215, 0, 0.15); }
        .pw-settings-btn::before { background: rgba(0, 255, 255, 0.15); }
        .pw-home-btn:hover { transform: translateY(-1px) scale(1.02); color: #ffd700; box-shadow: 0 2px 15px rgba(255, 215, 0, 0.15); border-color: #ffd700; }
        .pw-settings-btn:hover { transform: translateY(-1px) scale(1.02); color: #00ffff; box-shadow: 0 2px 15px rgba(0, 255, 255, 0.15); border-color: #00ffff; }
        .pw-home-btn:hover::before, .pw-settings-btn:hover::before { opacity: 1; }
        .pw-home-btn:active, .pw-settings-btn:active { transform: scale(0.95); }
        .pw-home-btn .home-icon, .pw-settings-btn .settings-icon { font-size: 12px; }
        .pw-home-btn .home-label, .pw-settings-btn .settings-label { font-size: 8px; }

        @keyframes slideUp {
            0% { opacity: 0; transform: translateX(-50%) translateY(20px) scale(0.85); }
            100% { opacity: 0.7; transform: translateX(-50%) translateY(0) scale(0.85); }
        }
        @keyframes fadeInNav {
            0% { opacity: 0; transform: translateY(-10px) scale(0.95); }
            100% { opacity: 1; transform: translateY(0) scale(1); }
        }

        .pw-subject-btn {
            display: flex; align-items: center; gap: 4px; padding: 4px 8px; border-radius: 30px;
            border: 1.5px solid transparent; background: rgba(255, 255, 255, 0.04); color: #ccc;
            cursor: pointer; font-size: 10px; font-weight: 600;
            transition: all 0.3s cubic-bezier(0.68, -0.55, 0.265, 1.55);
            text-decoration: none; white-space: nowrap;
            font-family: 'Segoe UI', Tahoma, Geneva, Verdana, sans-serif;
            position: relative; overflow: hidden; flex-shrink: 0;
            -webkit-user-select: none; user-select: none; -webkit-touch-callout: none;
            -webkit-tap-highlight-color: transparent;
        }
        .pw-subject-btn::before {
            content: ''; position: absolute; top: 0; left: 0; right: 0; bottom: 0;
            background: var(--btn-bg); opacity: 0; transition: opacity 0.3s ease; border-radius: 30px;
        }
        .pw-subject-btn:hover { transform: translateY(-2px) scale(1.02); color: white; box-shadow: 0 4px 20px rgba(0, 0, 0, 0.3); }
        .pw-subject-btn:hover::before { opacity: 1; }
        .pw-subject-btn:active { transform: scale(0.95); }
        .pw-subject-btn .icon-wrap {
            position: relative; z-index: 1; display: flex; align-items: center; justify-content: center;
            color: var(--btn-color); transition: color 0.3s ease;
        }
        .pw-subject-btn:hover .icon-wrap { color: white; }
        .pw-subject-btn .label { position: relative; z-index: 1; transition: color 0.3s ease; font-size: 9px; }
        .pw-subject-btn:hover .label { color: white; }
        .pw-subject-btn .label { display: none; }
        .pw-subject-btn .short { display: inline; position: relative; z-index: 1; font-weight: 700; transition: color 0.3s ease; }
        .pw-subject-btn:hover .short { color: white; }
        .pw-subject-btn.active {
            background: var(--btn-bg); border-color: var(--btn-color); color: white;
            box-shadow: 0 0 20px var(--btn-glow);
        }
        .pw-subject-btn.active .icon-wrap { color: white; }
        .pw-subject-btn .tooltip {
            position: absolute; bottom: calc(100% + 8px); left: 50%;
            transform: translateX(-50%) scale(0.8); background: rgba(0, 0, 0, 0.9); color: white;
            padding: 3px 10px; border-radius: 5px; font-size: 9px; opacity: 0; pointer-events: none;
            transition: all 0.3s ease; white-space: nowrap; border: 1px solid rgba(255, 255, 255, 0.1);
        }
        .pw-subject-btn:hover .tooltip { opacity: 1; transform: translateX(-50%) scale(1); }

        @media (max-width: 768px) {
            .pw-subject-nav { gap: 4px; padding: 3px 8px; border-radius: 30px; }
            .pw-subject-btn { padding: 2px 5px; font-size: 8px; gap: 2px; }
            .pw-subject-btn .label { display: none; }
            .pw-subject-btn .short { display: inline; }
            .pw-subject-btn .icon-wrap svg { width: 12px; height: 12px; }
            .pw-subject-nav.video-mode { bottom: 10px; padding: 4px 8px; gap: 3px; transform: translateX(-50%) scale(0.75); }
            .pw-subject-nav.video-mode:hover { transform: translateX(-50%) scale(0.8); }
            .pw-subject-nav.video-mode .pw-subject-btn { padding: 2px 4px; font-size: 7px; }
            .pw-subject-nav.video-mode .pw-subject-btn .icon-wrap svg { width: 10px; height: 10px; }
            .pw-home-btn, .pw-settings-btn { padding: 2px 4px; font-size: 7px; }
            .pw-home-btn .home-label, .pw-settings-btn .settings-label { display: none; }
            .pw-home-btn .home-icon, .pw-settings-btn .settings-icon { font-size: 10px; }
        }
    `;

    // ===== CONTROL DIALOG + FAB STYLES =====
    const PWX_CSS = `
        #pwx-root, #pwx-root * { box-sizing: border-box; font-family: 'Segoe UI', Tahoma, Geneva, Verdana, sans-serif; }
        #pwx-fab {
            position: fixed; right: 14px; bottom: 14px; width: 46px; height: 46px; border-radius: 50%;
            background: linear-gradient(135deg, #0a0a2e, #1a0033); border: 2px solid #00ffff; color: #00ffff;
            font-size: 22px; display: flex; align-items: center; justify-content: center; cursor: pointer;
            z-index: 2147483000; box-shadow: 0 0 18px rgba(0,255,255,0.35); opacity: 0.85;
            transition: transform .2s ease, opacity .2s ease; -webkit-user-select: none; user-select: none;
            -webkit-touch-callout: none; -webkit-tap-highlight-color: transparent; touch-action: manipulation;
        }
        #pwx-fab:active { transform: scale(0.9); opacity: 1; }
        #pwx-fab.open { transform: rotate(90deg); opacity: 1; }
        #pwx-fab .dot {
            position: absolute; top: 2px; right: 2px; width: 10px; height: 10px; border-radius: 50%;
            background: #ff4466; display: none; border: 1px solid #fff;
        }
        #pwx-fab.pwx-hidden { display: none !important; }
        #pwx-panel {
            position: fixed; right: 12px; bottom: 70px; width: min(94vw, 390px); max-height: 78vh;
            display: none; flex-direction: column; background: linear-gradient(135deg, #0a0a2e, #1a0033);
            border: 1.5px solid #00ffff; border-radius: 16px; z-index: 2147483000; color: #fff;
            box-shadow: 0 0 40px rgba(0,255,255,0.25); overflow: hidden;
        }
        #pwx-panel.show { display: flex; animation: pwxIn .25s ease; }
        @keyframes pwxIn { 0% { opacity: 0; transform: translateY(14px) scale(.96); } 100% { opacity: 1; transform: none; } }
        .pwx-head {
            display: flex; align-items: center; gap: 8px; padding: 10px 12px;
            border-bottom: 1px solid rgba(0,255,255,0.2); font-weight: 700; color: #00ffff; font-size: 14px;
        }
        .pwx-head .grow { flex: 1; }
        .pwx-orient { font-size: 10px; padding: 2px 8px; border-radius: 10px; background: rgba(0,255,255,0.12); color: #00ffff; font-weight: 700; }
        .pwx-x { background: #ff0044; color: #fff; border: none; border-radius: 50%; width: 26px; height: 26px; cursor: pointer; font-size: 13px; }
        .pwx-body { overflow-y: auto; padding: 10px 12px 12px; -webkit-overflow-scrolling: touch; }
        .pwx-body::-webkit-scrollbar { width: 5px; }
        .pwx-body::-webkit-scrollbar-thumb { background: #00ffff; border-radius: 10px; }
        .pwx-sec { background: rgba(255,255,255,0.05); border: 1px solid rgba(255,255,255,0.08); border-radius: 12px; padding: 10px; margin-bottom: 10px; }
        .pwx-lbl { font-size: 11px; font-weight: 700; color: #9ff; margin-bottom: 6px; display: flex; align-items: center; gap: 6px; }
        .pwx-lbl small { color: #aaa; font-weight: 600; }
        .pwx-url {
            font-size: 10px; color: #dfe; background: rgba(0,0,0,0.4); border: 1px solid rgba(255,255,255,0.12);
            border-radius: 8px; padding: 6px 8px; word-break: break-all; max-height: 64px; overflow-y: auto; margin-bottom: 6px;
        }
        .pwx-row { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; margin-bottom: 6px; font-size: 11px; color: #bbb; }
        .pwx-row:last-child { margin-bottom: 0; }
        .pwx-btn {
            background: rgba(0,255,255,0.12); color: #00ffff; border: 1px solid rgba(0,255,255,0.4);
            border-radius: 8px; padding: 5px 9px; font-size: 11px; font-weight: 700; cursor: pointer;
            -webkit-tap-highlight-color: transparent;
        }
        .pwx-btn:active { transform: scale(.95); }
        .pwx-btn.green { background: rgba(0,255,102,0.12); color: #00ff66; border-color: rgba(0,255,102,0.4); }
        .pwx-btn.gold { background: rgba(255,217,61,0.12); color: #ffd93d; border-color: rgba(255,217,61,0.4); }
        .pwx-btn.solid { background: linear-gradient(135deg, #00ffff, #0088ff); color: #000; border: none; width: 100%; padding: 10px; font-size: 14px; }
        .pwx-sel, .pwx-in {
            background: rgba(0,0,0,0.45); border: 1px solid rgba(255,255,255,0.15); color: #fff;
            border-radius: 6px; padding: 4px 6px; font-size: 12px;
        }
        .pwx-in.num { width: 54px; }
        .pwx-in.txt { flex: 1; min-width: 0; font-size: 10px; }
        .pwx-in:focus, .pwx-sel:focus { border-color: #00ffff; outline: none; }
        .pwx-crow { background: rgba(0,0,0,0.3); border: 1px solid rgba(255,255,255,0.08); border-radius: 10px; padding: 7px 8px; margin-bottom: 6px; }
        .pwx-crow .top { display: flex; align-items: center; gap: 6px; font-size: 11px; }
        .pwx-crow .num { background: #00ffff; color: #000; font-weight: 800; border-radius: 6px; padding: 1px 7px; font-size: 11px; }
        .pwx-crow .name { color: #cde; flex: 1; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 10px; }
        .pwx-crow .pct { color: #ffd93d; font-weight: 800; font-size: 13px; min-width: 42px; text-align: right; }
        .pwx-crow .meta { color: #889; font-size: 9px; margin: 3px 0; }
        .pwx-bar { height: 5px; background: rgba(255,255,255,0.1); border-radius: 5px; overflow: hidden; margin-bottom: 5px; }
        .pwx-bar i { display: block; height: 100%; width: 0; background: linear-gradient(90deg, #00ffff, #00ff66); transition: width .15s linear; }
        .pwx-card { border-radius: 12px; padding: 10px; margin-bottom: 10px; background: rgba(255,255,255,0.05); border: 1px solid rgba(255,255,255,0.08); border-left: 3px solid var(--c); }
        .pwx-card.flash { animation: pwxFlash .8s ease; }
        @keyframes pwxFlash { 0% { box-shadow: 0 0 0 0 var(--c); } 40% { box-shadow: 0 0 18px 2px var(--c); } 100% { box-shadow: none; } }
        .pwx-card .ttl { font-weight: 800; font-size: 13px; color: var(--c); margin-bottom: 8px; display: flex; align-items: center; gap: 6px; }
        .pwx-card .ttl .act { font-size: 9px; background: var(--c); color: #000; border-radius: 8px; padding: 1px 6px; display: none; }
        .pwx-card.is-active .ttl .act { display: inline-block; }
        .pwx-row label { min-width: 54px; font-weight: 700; color: #aaa; }
        .pwx-sw { display: flex; align-items: center; gap: 8px; font-size: 12px; color: #dff; }
        .pwx-sw input { width: 18px; height: 18px; accent-color: #00ffff; }
        .pwx-hint { font-size: 9px; color: #889; margin-top: 4px; line-height: 1.3; }
        #pwx-toast {
            position: fixed; left: 50%; bottom: 76px; transform: translateX(-50%); background: rgba(0,0,0,.88); color: #fff;
            border: 1px solid #00ffff; border-radius: 20px; padding: 6px 14px; font-size: 12px; z-index: 2147483001;
            opacity: 0; pointer-events: none; transition: opacity .25s ease; max-width: 85vw; text-align: center;
        }
        #pwx-toast.show { opacity: 1; }
    `;

    function addStyle(id, css) {
        const old = document.getElementById(id);
        if (old) old.remove();
        const el = document.createElement('style');
        el.id = id;
        el.textContent = css;
        document.head.appendChild(el);
    }

    addStyle('pw-style-nav', NAV_CSS);
    addStyle('pw-style-panel', panelStyles);
    addStyle('pw-style-pwx', PWX_CSS);

    // ===== TOAST =====
    let toastTimer = null;
    function showToast(msg) {
        const t = document.getElementById('pwx-toast');
        if (!t) { console.log(msg); return; }
        t.textContent = msg;
        t.classList.add('show');
        clearTimeout(toastTimer);
        toastTimer = setTimeout(() => t.classList.remove('show'), 1800);
    }

    // ===== COPY HELPER =====
    function fallbackCopy(text) {
        try {
            const ta = document.createElement('textarea');
            ta.value = text;
            ta.setAttribute('readonly', '');
            ta.style.cssText = 'position:fixed;top:-1000px;opacity:0;';
            document.body.appendChild(ta);
            ta.select();
            ta.setSelectionRange(0, ta.value.length);
            const ok = document.execCommand('copy');
            ta.remove();
            return ok;
        } catch (e) { return false; }
    }

    function copyText(text) {
        if (navigator.clipboard && window.isSecureContext) {
            return navigator.clipboard.writeText(text).then(() => true).catch(() => fallbackCopy(text));
        }
        return Promise.resolve(fallbackCopy(text));
    }

    // ===== FIND HEADER (geometry-checked: never uses a wrong / not-ready element) =====
    function isGoodHeader(el) {
        if (!el || el === document.body || el === document.documentElement) return false;
        if (el.closest && el.closest('[data-pw-ui]')) return false;
        const cs = window.getComputedStyle(el);
        if (cs.display === 'none' || cs.visibility === 'hidden') return false;
        const r = el.getBoundingClientRect();
        return r.width >= window.innerWidth * 0.5 &&
               r.height >= 24 && r.height <= 220 &&
               r.top > -5 && r.top < 140;
    }

    function findHeader() {
        const selectors = [
            'header', 'nav', '.navbar', '.header', '.top-header', '.main-header',
            '[class*="header"]', '[class*="navbar"]', '.app-header', '.site-header',
            '.header-container', '.top-nav', '.main-nav'
        ];

        for (const selector of selectors) {
            const els = document.querySelectorAll(selector);
            for (const el of els) {
                if (isGoodHeader(el)) return el;
            }
        }

        const children = document.body.children;
        for (let i = 0; i < Math.min(8, children.length); i++) {
            const child = children[i];
            if (child.tagName !== 'SCRIPT' && child.tagName !== 'STYLE' && isGoodHeader(child)) return child;
        }

        return null;
    }

    // ===== TOGGLE MINIMIZE =====
    let isMinimized = false;

    function toggleMinimize(nav) {
        isMinimized = !isMinimized;
        if (isMinimized) {
            nav.style.transform = 'translateX(-50%) scale(0.3)';
            nav.style.opacity = '0.2';
            nav.style.padding = '3px 6px';
            nav.style.borderRadius = '50px';
            setTimeout(() => {
                nav.style.transform = 'translateX(-50%) scale(0.35)';
                nav.style.opacity = '0.3';
            }, 100);
        } else {
            nav.style.transform = 'translateX(-50%) scale(0.85)';
            nav.style.opacity = '0.7';
            nav.style.padding = '6px 12px';
            setTimeout(() => {
                nav.style.transform = 'translateX(-50%) scale(0.85)';
            }, 300);
        }
    }

    // ===== NAVIGATION WITH PERSISTENT FLAG =====
    function navigateToSubject(subjectName) {
        const subjectSettings = getSubjectSettings(subjectName);
        localStorage.setItem('pw_pending_scroll', 'true');
        localStorage.setItem('pw_pending_subject', subjectName);
        console.log(`🔖 Scroll flag saved for ${subjectName}. Will scroll when page loads.`);
        window.location.href = subjectSettings.url;
    }

    function goToHome() {
        localStorage.setItem('pw_pending_scroll', 'true');
        localStorage.setItem('pw_force_reinject', 'true');
        console.log('🏠 Going Home...');
        window.location.href = 'https://www.pw.live/study-v2/study';
    }

    function forceReinjectIfNeeded() {
        const forceReinject = localStorage.getItem('pw_force_reinject');
        if (forceReinject === 'true') {
            localStorage.removeItem('pw_force_reinject');
            console.log('🔄 Force re-injection triggered!');
            setTimeout(() => {
                injectButtons();
                console.log('✅ Force re-injection complete!');
            }, 1500);
        }
    }

    // ===== LONG PRESS HELPER =====
    function attachLongPress(el, onLong, ms = 650) {
        let timer = null, sx = 0, sy = 0;
        el._pwLongFired = false;

        const cancel = () => { clearTimeout(timer); timer = null; };

        el.addEventListener('pointerdown', (e) => {
            if (e.pointerType === 'mouse' && e.button !== 0) return;
            el._pwLongFired = false;
            sx = e.clientX; sy = e.clientY;
            cancel();
            timer = setTimeout(() => {
                el._pwLongFired = true;
                if (navigator.vibrate) { try { navigator.vibrate(30); } catch (err) {} }
                onLong(e);
            }, ms);
        });
        el.addEventListener('pointermove', (e) => {
            if (timer && (Math.abs(e.clientX - sx) > 12 || Math.abs(e.clientY - sy) > 12)) cancel();
        });
        ['pointerup', 'pointercancel', 'pointerleave'].forEach(ev => el.addEventListener(ev, cancel));
        el.addEventListener('contextmenu', (e) => e.preventDefault());
    }

    // ===== INJECT BUTTONS (robust: waits for a ready header, self-checks layout) =====
    let navMode = null;          // 'video' | 'header' | 'float'
    let lastInjectUrl = '';
    let lastInjectTime = 0;
    let parentBackup = null;     // original inline style of the header we touched
    let forceFloat = false;      // set when header placement looked unstable
    let missCount = 0;
    const bootTime = Date.now();

    function restoreParent() {
        if (parentBackup && parentBackup.el) {
            if (parentBackup.style === null) parentBackup.el.removeAttribute('style');
            else parentBackup.el.setAttribute('style', parentBackup.style);
        }
        parentBackup = null;
    }

    function removeNav() {
        document.querySelectorAll('.pw-subject-nav').forEach(n => n.remove());
        restoreParent();
    }

    // returns true if buttons were placed, false if page was not ready yet
    function injectButtons(opts) {
        opts = opts || {};
        removeNav();

        const isVideo = isVideoPlayerPage();
        let mode = isVideo ? 'video' : (forceFloat ? 'float' : 'header');
        let header = null;

        if (mode === 'header') {
            header = findHeader();
            if (!header) {
                if (opts.allowFloat) mode = 'float';
                else return false;
            }
        }

        const currentUrl = window.location.href;

        const nav = document.createElement('div');
        nav.className = 'pw-subject-nav';
        nav.setAttribute('data-pw-ui', '1');
        if (mode === 'video') nav.classList.add('video-mode');
        if (mode === 'float') nav.classList.add('float-mode');

        const activeSubject = detectSubjectFromUrl(currentUrl);

        subjectList.forEach(sub => {
            const btn = document.createElement('button');
            btn.className = 'pw-subject-btn';
            btn.setAttribute('data-subject', sub.name);
            btn.style.setProperty('--btn-color', sub.color);
            btn.style.setProperty('--btn-bg', sub.bg);
            btn.style.setProperty('--btn-glow', `${sub.color}44`);

            if (activeSubject === sub.name) btn.classList.add('active');

            btn.innerHTML = `
                <span class="icon-wrap">${icons[sub.name]}</span>
                <span class="label">${sub.name}</span>
                <span class="short">${sub.short}</span>
                <span class="tooltip">${sub.name}</span>
            `;

            // tap = go to subject · long press = hide / show the ⚙️ icon
            btn.addEventListener('click', (e) => {
                if (btn._pwLongFired) {
                    btn._pwLongFired = false;
                    e.preventDefault();
                    e.stopPropagation();
                    return;
                }
                navigateToSubject(sub.name);
            });

            attachLongPress(btn, () => setFabHidden(!isFabHidden()));

            btn.addEventListener('mousedown', (e) => {
                if (e.button === 1) {
                    e.preventDefault();
                    window.open(settings.subjects[sub.name].url, '_blank');
                }
            });

            nav.appendChild(btn);
        });

        if (mode === 'video') {
            const homeBtn = document.createElement('button');
            homeBtn.className = 'pw-home-btn';
            homeBtn.innerHTML = `
                <span class="home-icon">🏠</span>
                <span class="home-label">Home</span>
            `;
            homeBtn.addEventListener('click', goToHome);
            homeBtn.addEventListener('mousedown', (e) => {
                if (e.button === 1) {
                    e.preventDefault();
                    window.open('https://www.pw.live/study-v2/study', '_blank');
                }
            });
            nav.appendChild(homeBtn);

            const minBtn = document.createElement('button');
            minBtn.className = 'pw-video-minimize-btn';
            minBtn.textContent = '−';
            minBtn.title = 'Minimize';
            minBtn.addEventListener('click', (e) => {
                e.stopPropagation();
                toggleMinimize(nav);
            });
            nav.appendChild(minBtn);

            nav.addEventListener('dblclick', () => {
                if (isMinimized) toggleMinimize(nav);
            });
        }

        const widthBefore = document.documentElement.scrollWidth;

        if (mode === 'video' || mode === 'float') {
            document.body.appendChild(nav);
        } else {
            nav.style.margin = '0 auto';
            nav.style.display = 'flex';
            nav.style.justifyContent = 'center';
            nav.style.minWidth = '0';

            let inserted = false;
            const headerChildren = header.children;
            for (let i = 0; i < headerChildren.length; i++) {
                const child = headerChildren[i];
                const rect = child.getBoundingClientRect();
                if (rect.left < 200 && i < 3) {
                    if (i + 1 < headerChildren.length) {
                        header.insertBefore(nav, headerChildren[i + 1]);
                        inserted = true;
                        break;
                    }
                }
            }

            if (!inserted) {
                if (header.firstChild) {
                    header.insertBefore(nav, header.firstChild.nextSibling || header.firstChild);
                } else {
                    header.appendChild(nav);
                }
            }

            const parent = nav.parentElement;
            if (parent && parent !== document.body && parent !== document.documentElement) {
                parentBackup = { el: parent, style: parent.getAttribute('style') };
                parent.style.display = 'flex';
                parent.style.alignItems = 'center';
                parent.style.justifyContent = 'center';
            }
        }

        navMode = mode;
        lastInjectUrl = currentUrl;
        lastInjectTime = Date.now();
        missCount = 0;

        if (mode === 'header') layoutCheck(nav, widthBefore);

        console.log(`✅ Subject buttons injected! (${mode.toUpperCase()} mode)`);
        return true;
    }

    // If header placement widened the page / pushed buttons off-screen → use floating bar instead
    function layoutCheck(nav, widthBefore) {
        [500, 2500].forEach(ms => setTimeout(() => {
            if (!nav.isConnected || navMode !== 'header' || forceFloat) return;
            const r = nav.getBoundingClientRect();
            const overflow = document.documentElement.scrollWidth > Math.max(widthBefore, window.innerWidth) + 6;
            const offscreen = r.width > window.innerWidth + 2 || r.right > window.innerWidth + 4 || r.left < -4;
            const invisible = r.width < 5 || r.height < 5;
            const tooTall = r.height > 90;
            if (overflow || offscreen || invisible || tooTall) {
                console.log('⚠️ Header placement looks unstable → switching to floating bar');
                forceFloat = true;
                injectButtons({ allowFloat: true });
            }
        }, ms));
    }

    // Keeps buttons alive & correct (re-render, SPA navigation, late video detection)
    function ensureNav() {
        if (!document.body) return;
        const now = Date.now();
        if (now - lastInjectTime < 700) return;

        const nav = document.querySelector('.pw-subject-nav');
        if (!nav) {
            missCount++;
            injectButtons({ allowFloat: missCount > 25 });
            return;
        }

        const urlChanged = location.href !== lastInjectUrl;
        const wantVideo = isVideoPlayerPage();
        const settling = now - bootTime < 15000;
        const flipped = (wantVideo && navMode !== 'video') || (!wantVideo && navMode === 'video');
        if (urlChanged || (settling && flipped)) {
            injectButtons({ allowFloat: true });
        }
    }

    // First placement: wait until the same header is seen twice (page settled)
    function startInjection() {
        let attempts = 0;
        let prevHeader = null;
        const iv = setInterval(() => {
            attempts++;
            if (document.querySelector('.pw-subject-nav')) { clearInterval(iv); return; }
            const last = attempts >= 25;

            if (isVideoPlayerPage()) {
                if (injectButtons({ allowFloat: true })) clearInterval(iv);
                return;
            }

            const h = findHeader();
            if ((h && h === prevHeader) || last) {
                if (injectButtons({ allowFloat: last })) { clearInterval(iv); return; }
            }
            prevHeader = h;
            if (last) clearInterval(iv);
        }, 300);
        intervals.push(iv);
    }

    // =====================================================
    // ===== FLOATING CONTROL DIALOG (NEW IN v5.2) =========
    // =====================================================
    let targetSubject = detectSubjectFromUrl(location.href) || subjectList[0].name;
    let lastSig = '';
    let containersCache = [];

    const keyOf = (name) => name.replace(/\s/g, '_');
    const $ = (id) => document.getElementById(id);

    function elLabel(el) {
        let s = el.tagName.toLowerCase();
        if (el.id) s += '#' + el.id;
        else if (typeof el.className === 'string' && el.className.trim()) {
            s += '.' + el.className.trim().split(/\s+/)[0];
        }
        return s.length > 34 ? s.slice(0, 34) + '…' : s;
    }

    function pctOf(el) {
        const max = el.scrollHeight - el.clientHeight;
        if (max <= 0) return 0;
        return Math.round((el.scrollTop / max) * 100);
    }

    function clampInt(id, fallback, min, max) {
        const input = $(id);
        const v = input ? parseInt(input.value) : NaN;
        if (!Number.isFinite(v)) return fallback;
        return Math.min(max, Math.max(min, v));
    }

    function buildCards() {
        const wrap = $('pwxCards');
        if (!wrap) return;
        const active = detectSubjectFromUrl(location.href);
        let html = '';
        subjectList.forEach(sub => {
            const s = getSubjectSettings(sub.name);
            const k = keyOf(sub.name);
            html += `
            <div class="pwx-card ${active === sub.name ? 'is-active' : ''}" id="pwxCard_${k}" style="--c:${sub.color}">
                <div class="ttl">${sub.name} <span class="act">CURRENT</span></div>
                <div class="pwx-row">
                    <label>📱 Portrait</label>
                    <span>Cont.</span><input class="pwx-in num" type="number" inputmode="numeric" min="1" max="30" id="pwxPC_${k}" value="${s.portraitContainer}">
                    <span>%</span><input class="pwx-in num" type="number" inputmode="numeric" min="0" max="100" id="pwxPP_${k}" value="${s.portraitPercentage}">
                </div>
                <div class="pwx-row">
                    <label>🔄 Landscape</label>
                    <span>Cont.</span><input class="pwx-in num" type="number" inputmode="numeric" min="1" max="30" id="pwxLC_${k}" value="${s.landscapeContainer}">
                    <span>%</span><input class="pwx-in num" type="number" inputmode="numeric" min="0" max="100" id="pwxLP_${k}" value="${s.landscapePercentage}">
                </div>
                <div class="pwx-row">
                    <label>🌐 URL</label>
                    <input class="pwx-in txt" type="text" id="pwxU_${k}" value="${(s.url || '').replace(/"/g, '&quot;')}" placeholder="Subject URL">
                </div>
                <div class="pwx-row">
                    <button class="pwx-btn" data-act="useurl" data-sub="${sub.name}">⤵ Use current URL</button>
                    <button class="pwx-btn gold" data-act="test" data-sub="${sub.name}">▶ Test</button>
                    <button class="pwx-btn green" data-act="save" data-sub="${sub.name}">💾 Save</button>
                </div>
            </div>`;
        });
        wrap.innerHTML = html;
    }

    function collectCard(name) {
        const k = keyOf(name);
        const cur = getSubjectSettings(name);
        cur.portraitContainer = clampInt(`pwxPC_${k}`, cur.portraitContainer, 1, 30);
        cur.portraitPercentage = clampInt(`pwxPP_${k}`, cur.portraitPercentage, 0, 100);
        cur.landscapeContainer = clampInt(`pwxLC_${k}`, cur.landscapeContainer, 1, 30);
        cur.landscapePercentage = clampInt(`pwxLP_${k}`, cur.landscapePercentage, 0, 100);
        const u = $(`pwxU_${k}`);
        if (u && u.value.trim()) cur.url = u.value.trim();
    }

    function flashCard(name) {
        const c = $(`pwxCard_${keyOf(name)}`);
        if (!c) return;
        c.classList.remove('flash');
        void c.offsetWidth;
        c.classList.add('flash');
    }

    function renderContainers() {
        const list = findScrollableContainers();
        containersCache = list;
        const box = $('pwxList');
        if (!box) return;

        const cnt = $('pwxCount');
        if (cnt) cnt.textContent = `(${list.length} found)`;

        const sig = list.length + '|' + list.map(el => el.scrollHeight + ':' + el.clientHeight).join(',');

        if (list.length === 0) {
            if (lastSig !== 'empty') {
                box.innerHTML = '<div class="pwx-hint">No scrollable containers detected yet. Open a page with lists / content and wait.</div>';
                lastSig = 'empty';
            }
            return;
        }

        // rebuild only when structure changed, otherwise only update live values
        const rowsExist = box.querySelectorAll('.pwx-crow').length === list.length;
        if (!rowsExist || lastSig !== sig) {
            let html = '';
            list.forEach((el, i) => {
                html += `
                <div class="pwx-crow" data-idx="${i}">
                    <div class="top">
                        <span class="num">#${i + 1}</span>
                        <span class="name">${elLabel(el)}</span>
                        <span class="pct" data-role="pct">${pctOf(el)}%</span>
                    </div>
                    <div class="meta" data-role="meta">content ${el.scrollHeight}px · view ${el.clientHeight}px · scrolled ${Math.round(el.scrollTop)}px</div>
                    <div class="pwx-bar"><i data-role="bar" style="width:${pctOf(el)}%"></i></div>
                    <div class="pwx-row">
                        <button class="pwx-btn" data-act="usec" data-mode="P" data-idx="${i}">📱 Use Portrait</button>
                        <button class="pwx-btn" data-act="usec" data-mode="L" data-idx="${i}">🔄 Use Landscape</button>
                        <button class="pwx-btn gold" data-act="goto" data-idx="${i}">👁 Flash</button>
                    </div>
                </div>`;
            });
            box.innerHTML = html;
            lastSig = sig;
        } else {
            box.querySelectorAll('.pwx-crow').forEach((row, i) => {
                const el = list[i];
                const p = pctOf(el);
                row.querySelector('[data-role="pct"]').textContent = p + '%';
                row.querySelector('[data-role="bar"]').style.width = p + '%';
                row.querySelector('[data-role="meta"]').textContent =
                    `content ${el.scrollHeight}px · view ${el.clientHeight}px · scrolled ${Math.round(el.scrollTop)}px`;
            });
        }
    }

    function tickLive() {
        const panel = $('pwx-panel');
        if (!panel || !panel.classList.contains('show')) return;

        const urlBox = $('pwxUrl');
        if (urlBox && urlBox.textContent !== location.href) urlBox.textContent = location.href;

        const o = $('pwxOrient');
        if (o) o.textContent = isLandscape() ? '🔄 LANDSCAPE' : '📱 PORTRAIT';

        renderContainers();
    }

    function openPanel() {
        const panel = $('pwx-panel');
        const fab = $('pwx-fab');
        if (!panel) return;
        targetSubject = detectSubjectFromUrl(location.href) || targetSubject;
        const sel = $('pwxTarget');
        if (sel) sel.value = targetSubject;
        buildCards();
        const chk = $('pwxShowFab');
        if (chk) chk.checked = !isFabHidden();
        panel.classList.add('show');
        fab.classList.add('open');
        lastSig = '';
        refreshFileInfo();
        tickLive();
    }

    function closePanel() {
        const panel = $('pwx-panel');
        const fab = $('pwx-fab');
        if (panel) panel.classList.remove('show');
        if (fab) fab.classList.remove('open');
    }

    // =====================================================
    // ===== SCRIPT EXPORT: copy / save to storage ==========
    // =====================================================
    const SCRIPT_FILENAME = 'pw-subject-buttons.js';

    function collectAllAndSave() {
        subjectList.forEach(sub => collectCard(sub.name));
        saveSettings(settings);
    }

    // Marker helper (built from pieces so the generator never matches its own code)
    const MK = (n) => '/*PW_' + n + '*/';

    // Rebuilds this exact script with the current settings baked in as defaults
    function buildScriptText() {
        const src = PWSubjectButtons.toString();

        const defaults = { subjects: {} };
        subjectList.forEach(sub => {
            defaults.subjects[sub.name] = { ...getSubjectSettings(sub.name) };
        });
        const json = JSON.stringify(defaults, null, 4).replace(/\n/g, '\n    ');

        const reDefaults = new RegExp('/\\*PW_DEFAULTS_START\\*/[\\s\\S]*?/\\*PW_DEFAULTS_END\\*/');
        const reBuild = new RegExp('/\\*PW_BUILD_START\\*/[\\s\\S]*?/\\*PW_BUILD_END\\*/');

        if (!reDefaults.test(src) || !reBuild.test(src)) {
            showToast('❌ Could not read script source in this environment');
            return null;
        }

        const out = src
            .replace(reDefaults, () => MK('DEFAULTS_START') + json + MK('DEFAULTS_END'))
            .replace(reBuild, () => MK('BUILD_START') + Date.now() + MK('BUILD_END'));

        const header = [
            '// ==UserScript==',
            '// @name         PW Subject Navigation Buttons v5.2 (custom settings)',
            '// @match        https://www.pw.live/*',
            '// @run-at       document-idle',
            '// @grant        none',
            '// ==/UserScript==',
            '',
            '// Generated from the ⚙️ dialog on ' + new Date().toLocaleString() + ' — your settings are baked in.',
            ''
        ].join('\n');

        return header + '\n(' + out + ')();\n';
    }

    // ----- tiny IndexedDB helper to remember the chosen file (SAF / file picker handle) -----
    function idbOpen() {
        return new Promise((resolve, reject) => {
            const req = indexedDB.open('pwx-db', 1);
            req.onupgradeneeded = () => req.result.createObjectStore('h');
            req.onsuccess = () => resolve(req.result);
            req.onerror = () => reject(req.error);
        });
    }
    async function idbGet(key) {
        const db = await idbOpen();
        return new Promise((resolve, reject) => {
            const r = db.transaction('h', 'readonly').objectStore('h').get(key);
            r.onsuccess = () => resolve(r.result);
            r.onerror = () => reject(r.error);
        });
    }
    async function idbSet(key, val) {
        const db = await idbOpen();
        return new Promise((resolve, reject) => {
            const r = db.transaction('h', 'readwrite').objectStore('h').put(val, key);
            r.onsuccess = () => resolve();
            r.onerror = () => reject(r.error);
        });
    }

    async function writeToHandle(handle, text) {
        const w = await handle.createWritable();
        await w.write(text);
        await w.close();
    }

    function downloadScript(text) {
        const blob = new Blob([text], { type: 'text/javascript' });
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = SCRIPT_FILENAME;
        a.style.display = 'none';
        document.body.appendChild(a);
        a.click();
        setTimeout(() => { a.remove(); URL.revokeObjectURL(url); }, 2000);
        showToast('⬇ Downloaded ' + SCRIPT_FILENAME + ' (Downloads folder)');
    }

    async function refreshFileInfo() {
        const el = $('pwxFileInfo');
        if (!el) return;
        let name = null;
        try {
            const h = await idbGet('script');
            if (h && h.name) name = h.name;
        } catch (e) {}
        el.textContent = name
            ? 'Linked file: ' + name + ' — "Save to file" overwrites it directly.'
            : 'First save opens the system file picker (SAF on Android); after that "Save to file" overwrites the same file directly. If the browser has no file picker, the script is downloaded instead.';
    }

    async function saveScriptToFile(forcePicker) {
        collectAllAndSave();
        const text = buildScriptText();
        if (!text) return;

        if (typeof window.showSaveFilePicker === 'function') {
            try {
                if (!forcePicker) {
                    try {
                        const saved = await idbGet('script');
                        if (saved) {
                            let perm = await saved.queryPermission({ mode: 'readwrite' });
                            if (perm !== 'granted') perm = await saved.requestPermission({ mode: 'readwrite' });
                            if (perm === 'granted') {
                                await writeToHandle(saved, text);
                                showToast('💾 Saved to ' + saved.name);
                                return;
                            }
                        }
                    } catch (e) {
                        console.log('Stored file unusable, asking for a new location', e);
                    }
                }

                const handle = await window.showSaveFilePicker({
                    suggestedName: SCRIPT_FILENAME,
                    types: [{ description: 'JavaScript', accept: { 'text/javascript': ['.js'] } }]
                });
                await writeToHandle(handle, text);
                try { await idbSet('script', handle); } catch (e) {}
                showToast('💾 Saved to ' + handle.name);
                refreshFileInfo();
                return;
            } catch (e) {
                if (e && e.name === 'AbortError') { showToast('Save cancelled'); return; }
                console.log('File picker failed, falling back to download', e);
            }
        }
        downloadScript(text);
    }

    function mountUI() {
        const old = $('pwx-root');
        if (old) old.remove();

        const root = document.createElement('div');
        root.id = 'pwx-root';
        root.setAttribute('data-pw-ui', '1');

        const optionsHtml = subjectList.map(s => `<option value="${s.name}">${s.name}</option>`).join('');

        root.innerHTML = `
            <div id="pwx-fab" class="${isFabHidden() ? 'pwx-hidden' : ''}" title="PW Control (tap: open · long press: hide this icon)">⚙️</div>
            <div id="pwx-panel">
                <div class="pwx-head">
                    <span>⚙️ PW Control</span>
                    <span class="pwx-orient" id="pwxOrient"></span>
                    <span class="grow"></span>
                    <button class="pwx-x" id="pwxClose">✕</button>
                </div>
                <div class="pwx-body">
                    <div class="pwx-sec">
                        <div class="pwx-lbl">🌐 Current URL</div>
                        <div class="pwx-url" id="pwxUrl"></div>
                        <div class="pwx-row">
                            <button class="pwx-btn" id="pwxCopy">📋 Copy</button>
                            <button class="pwx-btn green" id="pwxUseUrl">⤵ Use as URL for:</button>
                            <select class="pwx-sel" id="pwxTarget">${optionsHtml}</select>
                        </div>
                    </div>

                    <div class="pwx-sec">
                        <div class="pwx-lbl">📦 Live containers <small id="pwxCount"></small></div>
                        <div class="pwx-hint" style="margin:-2px 0 6px">Scroll the page and watch the % change. Pick the target subject above, then tap Use Portrait / Landscape to fill its card with that container # and the current %.</div>
                        <div id="pwxList"></div>
                    </div>

                    <div class="pwx-sec">
                        <label class="pwx-sw"><input type="checkbox" id="pwxShowFab"> Show ⚙️ icon</label>
                        <div class="pwx-hint">Long press any subject button to hide / show this ⚙️ icon. You can also long press the ⚙️ icon itself to hide it.</div>
                    </div>

                    <div id="pwxCards"></div>
                    <button class="pwx-btn solid" id="pwxSaveAll">💾 SAVE ALL SETTINGS</button>

                    <div class="pwx-sec" style="margin-top:10px">
                        <div class="pwx-lbl">📜 Script with your settings baked in</div>
                        <div class="pwx-row">
                            <button class="pwx-btn" id="pwxCopyScript">📄 Copy script</button>
                            <button class="pwx-btn green" id="pwxSaveScript">💾 Save to file</button>
                            <button class="pwx-btn gold" id="pwxSaveAs">📂 Save as…</button>
                        </div>
                        <div class="pwx-hint" id="pwxFileInfo"></div>
                    </div>
                </div>
            </div>
            <div id="pwx-toast"></div>
        `;
        document.body.appendChild(root);

        const fab = $('pwx-fab');
        const panel = $('pwx-panel');

        // FAB: tap = toggle dialog, long press = hide the icon
        fab.addEventListener('click', () => {
            if (fab._pwLongFired) { fab._pwLongFired = false; return; }
            if (panel.classList.contains('show')) closePanel(); else openPanel();
        });
        attachLongPress(fab, () => setFabHidden(true));

        $('pwxClose').addEventListener('click', closePanel);

        $('pwxCopy').addEventListener('click', () => {
            copyText(location.href).then(ok => showToast(ok ? '📋 URL copied!' : '❌ Copy failed'));
        });

        $('pwxTarget').addEventListener('change', (e) => { targetSubject = e.target.value; });

        $('pwxUseUrl').addEventListener('click', () => {
            const k = keyOf(targetSubject);
            const u = $(`pwxU_${k}`);
            if (u) { u.value = location.href; flashCard(targetSubject); }
            showToast(`🌐 URL filled for ${targetSubject} — press Save`);
        });

        $('pwxShowFab').addEventListener('change', (e) => setFabHidden(!e.target.checked));

        $('pwxSaveAll').addEventListener('click', () => {
            collectAllAndSave();
            showToast('✅ All settings saved');
            console.log('✅ Settings saved from dialog');
        });

        $('pwxCopyScript').addEventListener('click', () => {
            collectAllAndSave();
            const text = buildScriptText();
            if (!text) return;
            copyText(text).then(ok => showToast(ok
                ? `📄 Script copied (${Math.round(text.length / 1024)} KB) with your settings`
                : '❌ Copy failed — use Save to file'));
        });
        $('pwxSaveScript').addEventListener('click', () => saveScriptToFile(false));
        $('pwxSaveAs').addEventListener('click', () => saveScriptToFile(true));

        // containers list actions (delegated)
        $('pwxList').addEventListener('click', (e) => {
            const b = e.target.closest('button[data-act]');
            if (!b) return;
            const idx = parseInt(b.getAttribute('data-idx'));
            const el = containersCache[idx];
            if (!el) { showToast('Container changed, try again'); return; }
            const act = b.getAttribute('data-act');
            const k = keyOf(targetSubject);

            if (act === 'usec') {
                const mode = b.getAttribute('data-mode');
                const pct = pctOf(el);
                const cI = $(`pwx${mode}C_${k}`);
                const pI = $(`pwx${mode}P_${k}`);
                if (cI) cI.value = idx + 1;
                if (pI) pI.value = pct;
                flashCard(targetSubject);
                showToast(`${mode === 'P' ? '📱' : '🔄'} ${targetSubject}: container #${idx + 1} @ ${pct}% — press Save`);
            } else if (act === 'goto') {
                const prev = el.style.outline;
                el.style.outline = '3px solid #ff00ff';
                try { el.scrollIntoView({ block: 'nearest', behavior: 'smooth' }); } catch (err) {}
                setTimeout(() => { el.style.outline = prev; }, 1500);
            }
        });

        // cards actions (delegated)
        $('pwxCards').addEventListener('click', (e) => {
            const b = e.target.closest('button[data-act]');
            if (!b) return;
            const name = b.getAttribute('data-sub');
            const act = b.getAttribute('data-act');
            const k = keyOf(name);

            if (act === 'useurl') {
                $(`pwxU_${k}`).value = location.href;
                flashCard(name);
                showToast(`🌐 Current URL filled for ${name} — press Save`);
            } else if (act === 'save') {
                collectCard(name);
                saveSettings(settings);
                flashCard(name);
                showToast(`✅ ${name} saved`);
                console.log(`✅ ${name} saved`);
            } else if (act === 'test') {
                const land = isLandscape();
                const container = clampInt(land ? `pwxLC_${k}` : `pwxPC_${k}`, 1, 1, 30);
                const percentage = clampInt(land ? `pwxLP_${k}` : `pwxPP_${k}`, 100, 0, 100);
                showToast(`▶ Testing ${name}: #${container} @ ${percentage}%`);
                scrollForSubject(name, 10, { container, percentage });
            }
        });
    }

    // ===== CHECK FOR PENDING SCROLL =====
    function checkAndScroll() {
        const pendingScroll = localStorage.getItem('pw_pending_scroll');
        if (pendingScroll === 'true') {
            console.log('📜 PENDING SCROLL DETECTED!');
            localStorage.removeItem('pw_pending_scroll');

            const pendingSubject = localStorage.getItem('pw_pending_subject') || 'Physical Chemistry';
            localStorage.removeItem('pw_pending_subject');

            if (document.readyState === 'complete') {
                setTimeout(() => scrollForSubject(pendingSubject), 1000);
            } else {
                window.addEventListener('load', () => {
                    setTimeout(() => scrollForSubject(pendingSubject), 1500);
                });
            }
        }
    }

    // ===== SETUP MUTATION OBSERVER =====
    function setupObserver() {
        if (window._pwObserver) window._pwObserver.disconnect();

        let busy = false;
        const observer = new MutationObserver(() => {
            if (busy) return;
            busy = true;
            setTimeout(() => {
                busy = false;
                ensureNav();
                if (!document.getElementById('pwx-root')) mountUI();
                forceReinjectIfNeeded();
            }, 150);
        });

        observer.observe(document.body, { childList: true, subtree: true });
        window._pwObserver = observer;
        console.log('👀 Observer set up');
    }

    // ===== DESTROY (for clean re-paste) =====
    function destroy() {
        try { if (window._pwObserver) window._pwObserver.disconnect(); } catch (e) {}
        intervals.forEach(clearInterval);
        try { removeNav(); } catch (e) {}
        document.querySelectorAll('#pwx-root, #pwSettingsOverlay').forEach(n => n.remove());
        ['pw-style-nav', 'pw-style-panel', 'pw-style-pwx'].forEach(id => {
            const s = document.getElementById(id);
            if (s) s.remove();
        });
    }
    window.__PWNav = { destroy };

    // ===== MAIN =====
    function run() {
        console.log('%c🎯 PW SUBJECT NAVIGATION BUTTONS v5.2', 'color: #ff00ff; font-size: 20px; font-weight: bold;');
        console.log('%c⚙️ Floating control icon (bottom right) → URL, live containers, per-subject cards, script export', 'color: #00ffff; font-size: 14px;');
        console.log('%c👆 Long press a subject button to hide/show the ⚙️ icon', 'color: #ffd700; font-size: 14px;');

        forceReinjectIfNeeded();
        checkAndScroll();

        const start = () => {
            mountUI();
            startInjection();
            setupObserver();
            intervals.push(setInterval(tickLive, 400));
            intervals.push(setInterval(ensureNav, 1200));
        };

        // wait for the page to finish loading so the header is real (fixes first-load misplacement)
        let started = false;
        const begin = () => {
            if (started) return;
            started = true;
            setTimeout(start, 600);
        };
        if (document.readyState === 'complete') {
            begin();
        } else {
            window.addEventListener('load', begin, { once: true });
            setTimeout(begin, 5000);
        }
    }

    run();

})();
