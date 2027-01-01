// Writes the web's built-in theme files and what its engine makes of them,
// for the Android engine to read and be compared with.
// usage: node export-web-cases.mjs <web checkout> <android checkout>
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

const [web, droid] = process.argv.slice(2);
const load = file => import(pathToFileURL(join(web, file)).href);
const { readStyle, readColours, resolve, themeValues, mix, over } = await load('js/next/theme/engine.js');
const { checkColourFiles } = await load('js/next/theme/check.js');
const { STYLES, COLOURS } = await load('js/next/theme/themes.js');

const assets = join(droid, 'app/src/main/assets/themes');
for (const [kind, files] of [['style', STYLES], ['colours', COLOURS]]) {
    mkdirSync(join(assets, kind), { recursive: true });
    for (const [name, text] of Object.entries(files)) writeFileSync(join(assets, kind, `${name}.txt`), text.trimStart());
}

const cases = [];
for (const styleName of Object.keys(STYLES)) {
    for (const coloursName of Object.keys(COLOURS)) {
        for (const mode of ['light', 'dark']) {
            const { style } = readStyle(STYLES[styleName]);
            const { colours } = readColours(COLOURS[coloursName], mode);
            const { derived, swaps, checks } = resolve(style, colours, mode);
            const { vars } = themeValues(style, colours, mode);
            // A tile that is on, as css/next.css draws it, flattened onto the page.
            // Left out where a colour is see-through: the stylesheet mixes those another way.
            const solid = ['background', 'surface', 'text', 'muted', 'on'].every(role => colours[role].length === 7);
            let onTile = null;
            if (solid) {
                const page = colours.background;
                const surface = vars['--surface'];
                const dim = parseInt(derived.onDim) / 100;
                const text = colours.text;
                const look = {
                    fill: () => [colours.on, derived.onText, mix(derived.onText, colours.on, dim)],
                    tint: () => { const f = mix(colours.on, surface, 0.3); return [f, text, mix(text, f, dim)]; },
                    edge: () => { const f = mix(colours.on, surface, 0.14); return [f, text, mix(text, f, dim)]; },
                    invert: () => [text, page, mix(page, text, dim)],
                    bright: () => { const f = over(mode === 'light' ? '#fffffff0' : '#ffffff3d', page); return [f, text, mix(text, f, dim)]; },
                    outline: () => [surface, text, colours.muted],
                    pressed: () => [surface, text, colours.muted],
                }[style.selected]();
                onTile = { fill: look[0], ink: look[1], ink2: look[2] };
            }
            cases.push({
                onTile,
                style: styleName, colours: coloursName, mode, derived, swaps,
                surface: vars['--surface'], line: vars['--line'],
                checks: checks.map(c => ({ what: c.what, ratio: c.ratio, floor: c.floor })),
            });
        }
    }
}
const out = join(droid, 'app/src/test/resources');
mkdirSync(out, { recursive: true });
writeFileSync(join(out, 'theme-web-cases.json'), JSON.stringify({ cases, check: checkColourFiles(COLOURS) }));
console.log(cases.length, 'cases');
