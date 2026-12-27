"use strict";

const byId = (id) => document.getElementById(id);
const api = (path) => fetch(`/easy-redis/monitor/api/${path}`, {headers: {Accept: "application/json"}})
  .then((response) => {
    if (response.status === 404) return null;
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    return response.json();
  });
const render = (id, value) => {
  byId(id).textContent = value == null ? "无数据" : JSON.stringify(value, null, 2);
};

async function refresh() {
  const instance = byId("instance").value;
  if (!instance) {
    render("server", null);
    render("client", null);
    render("trends", null);
    return;
  }
  try {
    const [server, client, trends] = await Promise.all([
      api(`servers/${encodeURIComponent(instance)}`),
      api(`clients/${encodeURIComponent(instance)}`),
      api(`clients/${encodeURIComponent(instance)}/trends`)
    ]);
    render("server", server);
    render("client", client);
    render("trends", trends);
    byId("status").textContent = `已更新 ${new Date().toLocaleTimeString()}`;
  } catch (error) {
    byId("status").textContent = `读取失败：${error.message}`;
  }
}

async function initialize() {
  try {
    const overview = await api("overview");
    byId("application").textContent = `application: ${overview.application || "-"}`;
    byId("pod").textContent = `pod: ${overview.pod || "-"}`;
    byId("scrapeTime").textContent = `scrapeTime: ${overview.scrapeTime}`;
    const select = byId("instance");
    for (const name of overview.instances) {
      const option = document.createElement("option");
      option.value = name;
      option.textContent = name;
      select.appendChild(option);
    }
    select.addEventListener("change", refresh);
    await refresh();
    setInterval(refresh, 5000);
  } catch (error) {
    byId("status").textContent = `初始化失败：${error.message}`;
  }
}

initialize();
