import { AxiosHeaders, type AxiosResponse } from 'axios'

export function response<T>(data: T, status = 200): AxiosResponse<T> {
  return { data, status, statusText: '', headers: {}, config: { headers: new AxiosHeaders() } }
}
