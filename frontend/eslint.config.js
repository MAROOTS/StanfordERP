import js from '@eslint/js';
import globals from 'globals';
import react from 'eslint-plugin-react';
import reactHooks from 'eslint-plugin-react-hooks';

export default [
    { ignores: ['dist'] },
    js.configs.recommended,
    reactHooks.configs['recommended-latest'],
    {
        files: ['**/*.{js,jsx}'],
        languageOptions: { globals: globals.browser, parserOptions: { ecmaFeatures: { jsx: true } } },
        plugins: { react },
        // Without these two, ESLint reports every component that is only used in JSX as unused.
        rules: { 'react/jsx-uses-vars': 'error', 'react/jsx-no-undef': 'error' },
    },
];
