import { DatePickerInput, type DatePickerInputProps } from '@mantine/dates'
import '@mantine/dates/styles.css'

const ariaLabels = {
  previousMonth: 'Previous month',
  nextMonth: 'Next month',
  previousYear: 'Previous year',
  nextYear: 'Next year',
  previousDecade: 'Previous decade',
  nextDecade: 'Next decade',
  monthLevelControl: 'Choose month',
  yearLevelControl: 'Choose year',
}

export function StayDateInput(props: DatePickerInputProps) {
  return <DatePickerInput placeholder="Select date" maxDate="9999-12-31" withAsterisk
    valueFormat="DD MMM YYYY" ariaLabels={ariaLabels} {...props} />
}
