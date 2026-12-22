import { Button, createTheme, Input } from '@mantine/core'

export const theme = createTheme({
  primaryColor: 'pine',
  primaryShade: 7,
  colors: {
    pine: ['#edf7f4', '#d5eee7', '#acded1', '#79c9b8', '#4ab3a0',
      '#2d9987', '#177f70', '#096558', '#084f46', '#073e37'],
  },
  fontFamily: 'system-ui, sans-serif',
  defaultRadius: 'md',
  focusRing: 'auto',
  components: {
    Button: Button.extend({ defaultProps: { size: 'md' } }),
    Input: Input.extend({ defaultProps: { size: 'md' } }),
  },
})
