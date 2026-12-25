/** @type {import('tailwindcss').Config} */
const themed = (name) => `rgb(var(--${name}) / <alpha-value>)`;

export default {
  darkMode: ["class"],
  content: [
    "./index.html",
    "./src/**/*.{js,ts,jsx,tsx}",
  ],
  theme: {
    extend: {
      fontFamily: {
        sans: ['Inter Variable', 'system-ui', 'sans-serif'],
        mono: ['JetBrains Mono Variable', 'ui-monospace', 'monospace'],
      },
      fontSize: {
        // One step tighter than the default: the monospace face runs wide
        sm: ['0.8125rem', '1.25rem'],
      },
      colors: {
        // Signal green from the logo, same in both themes. Always carries ink text.
        primary: {
          DEFAULT: '#12b76a',
          light: '#2fc983',
          dark: '#0fa35e',
          foreground: '#0b1220',
        },
        background: themed('background'),
        foreground: themed('foreground'),
        surface: {
          DEFAULT: themed('surface'),
          elevated: themed('surface-elevated'),
        },
        muted: {
          DEFAULT: themed('muted'),
          foreground: themed('muted-foreground'),
        },
        card: {
          DEFAULT: themed('card'),
          foreground: themed('card-foreground'),
        },
        popover: {
          DEFAULT: themed('popover'),
          foreground: themed('popover-foreground'),
        },
        border: themed('border'),
        input: themed('input'),
        field: themed('field'),
        ring: themed('ring'),
        success: themed('success'),
        destructive: {
          DEFAULT: themed('destructive'),
          foreground: themed('destructive-foreground'),
        },
        warning: themed('warning'),
        info: themed('info'),
        chart: {
          1: themed('chart-1'),
          2: themed('chart-2'),
          3: themed('chart-3'),
          4: themed('chart-4'),
        },
        secondary: {
          DEFAULT: themed('secondary'),
          foreground: themed('secondary-foreground'),
        },
      },
      textColor: {
        // Green as text or icon: lighter on ink, darker on paper
        primary: {
          DEFAULT: themed('primary-text'),
          foreground: '#0b1220',
        },
      },
      borderRadius: {
        xl: '0.25rem',
        lg: '0.25rem',
        md: '0.1875rem',
        sm: '0.125rem',
      },
    },
  },
  plugins: [require("tailwindcss-animate")],
}
