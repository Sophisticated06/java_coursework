const API_BASE = "http://localhost:8080/api";

async function api(path, options = {}) {
  const isFormData = options.body instanceof FormData;
  const headers = {
    ...(isFormData ? {} : { "Content-Type": "application/json" }),
    ...(options.headers || {})
  };

  const response = await fetch(`${API_BASE}${path}`, {
    ...options,
    headers
  });

  const contentType = response.headers.get("content-type") || "";
  if (
    contentType.includes("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet") ||
    contentType.includes("text/csv") ||
    contentType.includes("application/octet-stream")
  ) {
    if (!response.ok) {
      throw new Error(`Ошибка экспорта (${response.status})`);
    }
    return response.blob();
  }

  const text = await response.text();
  let data = null;
  if (text) {
    try {
      data = JSON.parse(text);
    } catch {
      data = { message: text };
    }
  }

  if (!response.ok) {
    const errMsg = data?.error || data?.message || `Ошибка запроса (${response.status})`;
    throw new Error(errMsg);
  }

  return data;
}