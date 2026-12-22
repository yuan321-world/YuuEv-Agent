/** @type {import('tailwindcss').Config} */
export default {
  darkMode: 'class',
  content: ['./index.html', './src/**/*.{vue,js,ts,jsx,tsx}'],
  theme: {
    extend: {
      fontFamily: {
        sans: [
          'Inter',
          '-apple-system',
          'BlinkMacSystemFont',
          '"PingFang SC"',
          '"Microsoft YaHei"',
          'sans-serif',
        ],
      },
      colors: {
        surface: {
          light: '#ffffff',
          subtle: '#f9f9f9',
          dark: '#212121',
          sidebarDark: '#171717',
          elevatedDark: '#2f2f2f',
        },
      },
    },
  },
  plugins: [],
}
