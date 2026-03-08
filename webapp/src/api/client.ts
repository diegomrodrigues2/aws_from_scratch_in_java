const BASE_URL = process.env.REACT_APP_API_URL || '';

export class ApiError extends Error {
  constructor(public code: string, message: string) {
    super(message);
    this.name = 'ApiError';
  }
}

export async function apiGet<T>(path: string): Promise<T> {
  const response = await fetch(`${BASE_URL}${path}`);
  const data = await response.json();
  if (!response.ok) throw new ApiError(data.Error?.Code || 'UnknownError', data.Error?.Message || 'Unknown error');
  return data;
}

export async function apiPost<T>(path: string, body: object): Promise<T> {
  const response = await fetch(`${BASE_URL}${path}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
  const data = await response.json();
  if (!response.ok) throw new ApiError(data.Error?.Code || 'UnknownError', data.Error?.Message || 'Unknown error');
  return data;
}

export async function apiDelete<T>(path: string, body?: object): Promise<T> {
  const options: RequestInit = {
    method: 'DELETE',
    headers: { 'Content-Type': 'application/json' },
  };
  if (body) options.body = JSON.stringify(body);
  const response = await fetch(`${BASE_URL}${path}`, options);
  const data = await response.json();
  if (!response.ok) throw new ApiError(data.Error?.Code || 'UnknownError', data.Error?.Message || 'Unknown error');
  return data;
}
