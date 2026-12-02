/* 사용자 설정(글꼴/크기/테마)을 localStorage 에 저장하고 모든 화면에 적용한다. */
(function () {
    var KEY = 'labSettings';
    var DEFAULTS = {
        uiFont: '"Malgun Gothic", "Apple SD Gothic Neo", system-ui, sans-serif',
        uiFontCustom: '',
        codeFont: 'Consolas, "D2Coding", monospace',
        codeFontCustom: '',
        uiSize: 16, codeSize: 14, lineHeight: 1.6, contentWidth: 980,
        theme: 'light', accent: '#c74634', webFonts: false
    };
    var ACCENT_SOFT = {'#c74634': '#fdeceb', '#2563eb': '#e8f0ff', '#168a55': '#e5f6ed', '#7c3aed': '#f0e9ff', '#374151': '#eceef2'};

    function load() {
        var s = {};
        try { s = JSON.parse(localStorage.getItem(KEY) || '{}') || {}; } catch (e) { s = {}; }
        var o = {};
        for (var k in DEFAULTS) o[k] = (s[k] !== undefined && s[k] !== null && s[k] !== '') || k.indexOf('Custom') > 0 ? s[k] : DEFAULTS[k];
        for (k in DEFAULTS) if (o[k] === undefined) o[k] = DEFAULTS[k];
        return o;
    }
    function save(s) { try { localStorage.setItem(KEY, JSON.stringify(s)); } catch (e) { /* 저장 불가 환경은 무시 */ } }

    function quote(name) {
        name = (name || '').trim();
        if (!name) return '';
        return /[,"']/.test(name) ? name : '"' + name + '"';
    }
    function apply(s) {
        s = s || load();
        var r = document.documentElement, st = r.style;
        var ui = s.uiFontCustom && s.uiFontCustom.trim() ? quote(s.uiFontCustom) + ', ' + s.uiFont : s.uiFont;
        var code = s.codeFontCustom && s.codeFontCustom.trim() ? quote(s.codeFontCustom) + ', ' + s.codeFont : s.codeFont;
        st.setProperty('--font-ui', ui);
        st.setProperty('--font-code', code);
        st.setProperty('--fs-ui', s.uiSize + 'px');
        st.setProperty('--fs-code', s.codeSize + 'px');
        st.setProperty('--lh', String(s.lineHeight));
        st.setProperty('--content-w', s.contentWidth + 'px');
        st.setProperty('--accent', s.accent);
        st.setProperty('--accent-soft', r.getAttribute('data-theme') === 'dark' ? '#3a1f1c' : (ACCENT_SOFT[s.accent] || '#fdeceb'));
        var link = document.getElementById('lab-webfonts');
        if (s.webFonts && !link) {
            link = document.createElement('link');
            link.id = 'lab-webfonts';
            link.rel = 'stylesheet';
            link.href = 'https://fonts.googleapis.com/css2?family=Nanum+Gothic&family=Nanum+Gothic+Coding&family=Nanum+Myeongjo&family=Nanum+Pen+Script&family=Nanum+Brush+Script&display=swap';
            document.head.appendChild(link);
        } else if (!s.webFonts && link) {
            link.remove();
        }
        var theme = s.theme;
        if (theme === 'system') theme = window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
        r.setAttribute('data-theme', theme);
        if (theme === 'dark') st.removeProperty('--accent-soft');
    }
    window.LabSettings = {load: load, save: save, apply: apply, DEFAULTS: DEFAULTS, ACCENT_SOFT: ACCENT_SOFT};
    apply(load());
})();
