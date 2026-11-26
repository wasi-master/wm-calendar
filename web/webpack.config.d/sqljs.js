// Serves sql.js (SQLite compiled to WebAssembly) from the app's root, next to index.html:
// sql-wasm.js, which index.html loads as a plain script (it defines the global initSqlJs), and
// sql-wasm.wasm, which initSqlJs fetches through locateFile in wmcal.js. Emitting them as webpack
// assets puts them in the development server's output and in the production bundle alike, and
// require.resolve finds the npm package wherever Kotlin's build installed it. The package's main
// entry (dist/sql-wasm.js) is resolved rather than a path inside it, which works whether or not
// the package lists ./dist/* in its exports. Kotlin appends this file to the webpack config it
// generates, with `config` in scope.
;(function (config) {
    const fs = require('fs');
    const path = require('path');
    const webpack = require('webpack');

    const dist = path.dirname(require.resolve('sql.js'));
    const files = ['sql-wasm.js', 'sql-wasm.wasm'];

    config.plugins = config.plugins || [];
    config.plugins.push({
        apply(compiler) {
            compiler.hooks.thisCompilation.tap('WmCalendarSqlJs', (compilation) => {
                compilation.hooks.processAssets.tap(
                    { name: 'WmCalendarSqlJs', stage: webpack.Compilation.PROCESS_ASSETS_STAGE_ADDITIONAL },
                    () => {
                        for (const name of files) {
                            const file = path.join(dist, name);
                            compilation.fileDependencies.add(file);
                            // minimized: already built for release, so Terser leaves the script alone.
                            compilation.emitAsset(name, new webpack.sources.RawSource(fs.readFileSync(file)), { minimized: true });
                        }
                    },
                );
            });
        },
    });
})(config);
