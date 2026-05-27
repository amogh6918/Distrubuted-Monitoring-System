/* ═══════════════════════════════════════════════════════════════════════════
   Distributed Monitor — Dashboard App (JavaScript)
   Polls the REST API every 3 seconds and renders live agent cards + charts.
   ═══════════════════════════════════════════════════════════════════════════ */

(() => {
    'use strict';

    // ── Config ──────────────────────────────────────────────────────────────
    const API_BASE = '';  // same origin
    const POLL_INTERVAL = 3000;

    // ── State ───────────────────────────────────────────────────────────────
    let agents = [];
    let cpuChart = null;
    let chartHistory = {};  // agentId → [{timestamp, cpu}, ...]
    let pollTimer = null;

    // ── DOM refs ────────────────────────────────────────────────────────────
    const $agentsGrid      = document.getElementById('agents-grid');
    const $noAgents        = document.getElementById('no-agents');
    const $totalAgents     = document.getElementById('total-agents');
    const $avgCpu          = document.getElementById('avg-cpu');
    const $totalRam        = document.getElementById('total-ram');
    const $onlineCount     = document.getElementById('online-count');
    const $agentCountBadge = document.getElementById('agent-count-badge');
    const $connStatus      = document.getElementById('connection-status');
    const $connText        = $connStatus.querySelector('.status-text');
    const $clock           = document.getElementById('live-clock');
    const $lastUpdate      = document.getElementById('last-update');
    const $chartsSection   = document.getElementById('charts-section');
    const $chartAgentSel   = document.getElementById('chart-agent-select');
    const $chartLimitSel   = document.getElementById('chart-limit-select');

    // ── Chart colours per agent (rotating palette) ──────────────────────────
    const CHART_COLORS = [
        '#00d4ff', '#7c3aed', '#06d6a0', '#ff9f43', '#f368e0',
        '#ff4757', '#2ed573', '#1e90ff', '#ffa502', '#a29bfe'
    ];
    let colorIndex = 0;
    const agentColorMap = {};
    function getAgentColor(agentId) {
        if (!agentColorMap[agentId]) {
            agentColorMap[agentId] = CHART_COLORS[colorIndex % CHART_COLORS.length];
            colorIndex++;
        }
        return agentColorMap[agentId];
    }

    // ── Clock ───────────────────────────────────────────────────────────────
    function updateClock() {
        const now = new Date();
        $clock.textContent = now.toLocaleTimeString('en-GB', { hour12: false });
    }
    setInterval(updateClock, 1000);
    updateClock();

    // ── API Fetch ───────────────────────────────────────────────────────────
    async function fetchAgents() {
        const res = await fetch(`${API_BASE}/api/agents`);
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        return res.json();
    }

    async function fetchHistory(agentId, limit) {
        const res = await fetch(`${API_BASE}/api/metrics/history?agent=${encodeURIComponent(agentId)}&limit=${limit}`);
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        return res.json();
    }

    // ── Poll Loop ───────────────────────────────────────────────────────────
    async function poll() {
        try {
            agents = await fetchAgents();
            setConnected(true);
            renderSummary();
            renderAgentCards();
            updateChartData();
            $lastUpdate.textContent = new Date().toLocaleTimeString('en-GB', { hour12: false });
        } catch (err) {
            console.error('Poll error:', err);
            setConnected(false);
        }
    }

    function setConnected(ok) {
        $connStatus.classList.toggle('disconnected', !ok);
        $connText.textContent = ok ? 'Live' : 'Disconnected';
    }

    // ── Summary Bar ─────────────────────────────────────────────────────────
    function renderSummary() {
        const online = agents.filter(a => a.status === 'ONLINE');
        $totalAgents.textContent = agents.length;
        $onlineCount.textContent = online.length;
        $agentCountBadge.textContent = `${agents.length} node${agents.length !== 1 ? 's' : ''}`;

        if (agents.length > 0) {
            const avgCpu = agents.reduce((sum, a) => sum + a.cpuPercent, 0) / agents.length;
            $avgCpu.innerHTML = `${avgCpu.toFixed(1)}<small>%</small>`;

            const totalRamGb = agents.reduce((sum, a) => sum + a.ramTotalMb, 0) / 1024;
            $totalRam.innerHTML = `${totalRamGb.toFixed(1)}<small> GB</small>`;
        } else {
            $avgCpu.innerHTML = `0<small>%</small>`;
            $totalRam.innerHTML = `0<small> GB</small>`;
        }
    }

    // ── Agent Cards ─────────────────────────────────────────────────────────
    function renderAgentCards() {
        if (agents.length === 0) {
            $noAgents.style.display = '';
            // Remove all cards except no-agents
            Array.from($agentsGrid.children).forEach(el => {
                if (el.id !== 'no-agents') el.remove();
            });
            $chartsSection.style.display = 'none';
            return;
        }

        $noAgents.style.display = 'none';
        $chartsSection.style.display = '';

        const existingIds = new Set();

        agents.forEach((agent, index) => {
            existingIds.add(agent.agentId);
            let card = document.getElementById(`card-${agent.agentId}`);
            if (!card) {
                card = createAgentCard(agent);
                card.style.animationDelay = `${index * 0.08}s`;
                $agentsGrid.appendChild(card);
            }
            updateAgentCard(card, agent);
        });

        // Remove cards for agents that no longer exist
        Array.from($agentsGrid.children).forEach(el => {
            if (el.id === 'no-agents') return;
            const id = el.id.replace('card-', '');
            if (!existingIds.has(id)) el.remove();
        });

        // Update chart agent select
        updateAgentSelect();
    }

    function createAgentCard(agent) {
        const card = document.createElement('div');
        card.id = `card-${agent.agentId}`;
        card.className = 'agent-card';

        const circumference = 2 * Math.PI * 36; // radius = 36 for the gauge

        card.innerHTML = `
            <div class="agent-card-header">
                <span class="agent-name">${escapeHtml(agent.agentId)}</span>
                <span class="agent-status-badge">ONLINE</span>
            </div>
            <div class="metrics-row">
                <div class="cpu-gauge-wrapper">
                    <svg viewBox="0 0 90 90">
                        <circle class="gauge-bg" cx="45" cy="45" r="36"/>
                        <circle class="gauge-fill" cx="45" cy="45" r="36"
                                stroke-dasharray="${circumference}"
                                stroke-dashoffset="${circumference}"
                                stroke="url(#gauge-grad-${agent.agentId})"/>
                        <defs>
                            <linearGradient id="gauge-grad-${agent.agentId}" x1="0%" y1="0%" x2="100%" y2="100%">
                                <stop offset="0%" stop-color="#00d4ff"/>
                                <stop offset="100%" stop-color="#7c3aed"/>
                            </linearGradient>
                        </defs>
                    </svg>
                    <div class="gauge-text">
                        <span class="gauge-value">0%</span>
                        <span class="gauge-label">CPU</span>
                    </div>
                </div>
                <div class="metric-bars">
                    <div class="metric-bar-group">
                        <label>
                            <span>RAM</span>
                            <span class="ram-detail">—</span>
                        </label>
                        <div class="metric-bar">
                            <div class="metric-bar-fill ram" style="width: 0%"></div>
                        </div>
                    </div>
                    <div class="metric-bar-group">
                        <label>
                            <span>Disk</span>
                            <span class="disk-detail">—</span>
                        </label>
                        <div class="metric-bar">
                            <div class="metric-bar-fill disk" style="width: 0%"></div>
                        </div>
                    </div>
                </div>
            </div>
            <div class="agent-card-footer">
                <span class="last-seen">Last seen: —</span>
                <button class="view-history-btn" data-agent="${escapeHtml(agent.agentId)}">View History</button>
            </div>
        `;

        // History button click → scroll to chart and select this agent
        card.querySelector('.view-history-btn').addEventListener('click', (e) => {
            const agentId = e.target.dataset.agent;
            $chartAgentSel.value = agentId;
            loadChartForAgent(agentId);
            $chartsSection.scrollIntoView({ behavior: 'smooth' });
        });

        return card;
    }

    function updateAgentCard(card, agent) {
        const isOnline = agent.status === 'ONLINE';
        card.classList.toggle('offline', !isOnline);

        // Status badge
        const badge = card.querySelector('.agent-status-badge');
        badge.textContent = isOnline ? 'ONLINE' : 'OFFLINE';

        // CPU gauge
        const circumference = 2 * Math.PI * 36;
        const offset = circumference - (agent.cpuPercent / 100) * circumference;
        const gaugeFill = card.querySelector('.gauge-fill');
        gaugeFill.style.strokeDashoffset = offset;

        // Change gauge color based on CPU %
        const gradStops = card.querySelectorAll(`#gauge-grad-${CSS.escape(agent.agentId)} stop`);
        if (agent.cpuPercent > 85) {
            gradStops[0].setAttribute('stop-color', '#ff4757');
            gradStops[1].setAttribute('stop-color', '#c0392b');
        } else if (agent.cpuPercent > 60) {
            gradStops[0].setAttribute('stop-color', '#ff9f43');
            gradStops[1].setAttribute('stop-color', '#ee5a24');
        } else {
            gradStops[0].setAttribute('stop-color', '#00d4ff');
            gradStops[1].setAttribute('stop-color', '#7c3aed');
        }

        card.querySelector('.gauge-value').textContent = `${agent.cpuPercent.toFixed(1)}%`;

        // RAM bar
        const ramPct = agent.ramUsedPercent || 0;
        const ramFill = card.querySelector('.metric-bar-fill.ram');
        ramFill.style.width = `${Math.min(ramPct, 100)}%`;
        ramFill.className = `metric-bar-fill ram ${ramPct > 85 ? 'critical' : ramPct > 60 ? 'warning' : ''}`;
        card.querySelector('.ram-detail').textContent =
            `${formatMb(agent.ramUsedMb)} / ${formatMb(agent.ramTotalMb)}`;

        // Disk bar
        const diskPct = agent.diskUsedPercent || 0;
        const diskFill = card.querySelector('.metric-bar-fill.disk');
        diskFill.style.width = `${Math.min(diskPct, 100)}%`;
        diskFill.className = `metric-bar-fill disk ${diskPct > 85 ? 'critical' : diskPct > 60 ? 'warning' : ''}`;
        card.querySelector('.disk-detail').textContent =
            `${agent.diskUsedGb.toFixed(1)} GB / ${agent.diskTotalGb.toFixed(1)} GB`;

        // Last seen
        const lastSeen = new Date(agent.timestamp);
        card.querySelector('.last-seen').textContent = `Last seen: ${lastSeen.toLocaleTimeString('en-GB', { hour12: false })}`;
    }

    // ── Chart ───────────────────────────────────────────────────────────────
    function initChart() {
        const ctx = document.getElementById('cpu-chart').getContext('2d');
        cpuChart = new Chart(ctx, {
            type: 'line',
            data: { labels: [], datasets: [] },
            options: {
                responsive: true,
                maintainAspectRatio: false,
                interaction: { mode: 'index', intersect: false },
                plugins: {
                    legend: {
                        labels: {
                            color: '#8892b0',
                            font: { family: 'Inter', size: 12 },
                            usePointStyle: true,
                            pointStyle: 'circle'
                        }
                    },
                    tooltip: {
                        backgroundColor: 'rgba(13, 17, 41, 0.95)',
                        titleColor: '#e8eaf6',
                        bodyColor: '#8892b0',
                        borderColor: 'rgba(0, 212, 255, 0.2)',
                        borderWidth: 1,
                        cornerRadius: 8,
                        titleFont: { family: 'Inter', weight: '600' },
                        bodyFont: { family: 'JetBrains Mono', size: 12 },
                        callbacks: {
                            label: (ctx) => `  ${ctx.dataset.label}: ${ctx.parsed.y.toFixed(1)}%`
                        }
                    }
                },
                scales: {
                    x: {
                        grid: { color: 'rgba(255,255,255,0.03)' },
                        ticks: { color: '#5a6380', font: { family: 'JetBrains Mono', size: 10 }, maxTicksLimit: 12 }
                    },
                    y: {
                        min: 0, max: 100,
                        grid: { color: 'rgba(255,255,255,0.03)' },
                        ticks: {
                            color: '#5a6380',
                            font: { family: 'JetBrains Mono', size: 10 },
                            callback: v => v + '%'
                        }
                    }
                },
                elements: {
                    line: { tension: 0.35, borderWidth: 2 },
                    point: { radius: 0, hoverRadius: 5, hoverBorderWidth: 2 }
                }
            }
        });
    }

    function updateChartData() {
        // Accumulate latest CPU readings per agent
        agents.forEach(a => {
            if (!chartHistory[a.agentId]) chartHistory[a.agentId] = [];
            const history = chartHistory[a.agentId];
            const last = history[history.length - 1];
            if (!last || last.timestamp !== a.timestamp) {
                history.push({ timestamp: a.timestamp, cpu: a.cpuPercent });
                if (history.length > 120) history.shift(); // keep max 120 points
            }
        });

        // Rebuild chart datasets
        const selectedAgent = $chartAgentSel.value;
        const agentIds = selectedAgent === '__all__'
            ? agents.map(a => a.agentId)
            : [selectedAgent];

        const datasets = [];
        let maxLen = 0;

        agentIds.forEach(id => {
            const history = chartHistory[id] || [];
            maxLen = Math.max(maxLen, history.length);
            const color = getAgentColor(id);
            datasets.push({
                label: id,
                data: history.map(h => h.cpu),
                borderColor: color,
                backgroundColor: color + '18',
                fill: true
            });
        });

        // Labels = time from the longest series
        const longestId = agentIds.reduce((a, b) =>
            ((chartHistory[a] || []).length >= (chartHistory[b] || []).length ? a : b), agentIds[0]);
        const longestHistory = chartHistory[longestId] || [];
        const labels = longestHistory.map(h =>
            new Date(h.timestamp).toLocaleTimeString('en-GB', { hour12: false })
        );

        if (cpuChart) {
            cpuChart.data.labels = labels;
            cpuChart.data.datasets = datasets;
            cpuChart.update('none'); // no animation on data update for performance
        }
    }

    async function loadChartForAgent(agentId) {
        const limit = parseInt($chartLimitSel.value);
        try {
            const history = await fetchHistory(agentId, limit);
            // history comes newest-first; reverse for chart
            chartHistory[agentId] = history.reverse().map(h => ({
                timestamp: h.timestamp,
                cpu: h.cpuPercent
            }));
            updateChartData();
        } catch (err) {
            console.error('Failed to load history:', err);
        }
    }

    function updateAgentSelect() {
        const current = $chartAgentSel.value;
        const optionValues = new Set(Array.from($chartAgentSel.options).map(o => o.value));

        agents.forEach(a => {
            if (!optionValues.has(a.agentId)) {
                const opt = document.createElement('option');
                opt.value = a.agentId;
                opt.textContent = a.agentId;
                $chartAgentSel.appendChild(opt);
            }
        });

        // Restore selection
        if (current && Array.from($chartAgentSel.options).some(o => o.value === current)) {
            $chartAgentSel.value = current;
        }
    }

    // ── Event Listeners ─────────────────────────────────────────────────────
    $chartAgentSel.addEventListener('change', () => {
        const selected = $chartAgentSel.value;
        if (selected !== '__all__') {
            loadChartForAgent(selected);
        } else {
            updateChartData();
        }
    });

    $chartLimitSel.addEventListener('change', () => {
        const selected = $chartAgentSel.value;
        if (selected !== '__all__') {
            loadChartForAgent(selected);
        }
    });

    // ── Helpers ─────────────────────────────────────────────────────────────
    function formatMb(mb) {
        if (mb >= 1024) return `${(mb / 1024).toFixed(1)} GB`;
        return `${Math.round(mb)} MB`;
    }

    function escapeHtml(str) {
        const div = document.createElement('div');
        div.textContent = str;
        return div.innerHTML;
    }

    // ── Init ────────────────────────────────────────────────────────────────
    function start() {
        initChart();
        poll(); // first poll immediately
        pollTimer = setInterval(poll, POLL_INTERVAL);
    }

    // Wait for DOM + Chart.js
    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', start);
    } else {
        start();
    }

})();
