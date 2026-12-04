const el = (id) => document.getElementById(id);

function applyPassLabels() {
  document.querySelectorAll("h1, h2, h3, label, button, span, div, small, p").forEach((node) => {
    if (node.children.length === 0 && typeof node.textContent === "string") {
      if (node.textContent.includes("Отметка по карте")) {
        node.textContent = node.textContent.replaceAll("Отметка по карте", "Отметка по пропуску");
      }
      if (node.textContent.includes("Считыватель (ID карты)")) {
        node.textContent = node.textContent.replaceAll("Считыватель (ID карты)", "Считыватель (ID пропуска)");
      }
    }
  });
}

applyPassLabels();

function ensureDeleteGroupButton() {
  if (el("deleteActiveGroupBtn")) return el("deleteActiveGroupBtn");
  const titleNode = el("activeGroupTitle");
  if (!titleNode || !titleNode.parentElement) return null;

  const btn = document.createElement("button");
  btn.id = "deleteActiveGroupBtn";
  btn.type = "button";
  btn.className = "btn-danger";
  btn.textContent = "Удалить группу";
  btn.style.marginLeft = "12px";

  titleNode.insertAdjacentElement("afterend", btn);
  btn.addEventListener("click", async () => {
    if (!state.activeGroupId) return;
    const gName = state.board?.group?.name || "";
    const label = gName ? `«${gName}»` : "эту группу";
    if (!confirm(`Удалить группу ${label} и все связанные данные (участников, занятия, лабораторные и практические работы, отметки)?`)) {
      return;
    }
    try {
      await api(`/groups/${state.activeGroupId}`, { method: "DELETE" });
      state.activeGroupId = null;
      state.board = null;
      await loadGroups();
    } catch (err) {
      alert(`Не удалось удалить группу: ${err.message}`);
    }
  });

  return btn;
}

function setAuthMode(mode) {
  state.authMode = mode;
  el("tabLogin").classList.toggle("active", mode === "login");
  el("tabRegister").classList.toggle("active", mode === "register");
  el("emailField").classList.toggle("hidden", mode !== "register");
  el("authEmail").required = mode === "register";
  el("authSubmitBtn").textContent = mode === "login" ? "Войти в личный кабинет" : "Зарегистрироваться";
  el("authMessage").textContent = "";
}

el("tabLogin").addEventListener("click", () => setAuthMode("login"));
el("tabRegister").addEventListener("click", () => setAuthMode("register"));

el("authForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const msg = el("authMessage");
  msg.className = "msg";
  msg.textContent = "";
  try {
    const teacher = await api("/auth", {
      method: "POST",
      body: JSON.stringify({
        mode: state.authMode,
        login: el("authLogin").value.trim(),
        password: el("authPassword").value,
        email: el("authEmail").value.trim()
      })
    });
    state.teacher = teacher;
    el("authView").classList.add("hidden");
    el("portalView").classList.remove("hidden");
    el("teacherBadge").textContent = `${teacher.login} · ${teacher.email}`;
    el("teacherBadge").classList.remove("hidden");
    el("logoutBtn").classList.remove("hidden");
    applyPassLabels();
    await loadGroups();
  } catch (err) {
    msg.className = "msg err";
    msg.textContent = err.message;
  }
});

el("logoutBtn").addEventListener("click", () => {
  state.teacher = null;
  state.groups = [];
  state.activeGroupId = null;
  state.board = null;
  el("portalView").classList.add("hidden");
  el("logoutBtn").classList.add("hidden");
  el("teacherBadge").classList.add("hidden");
  el("authView").classList.remove("hidden");
});

async function loadGroups() {
  state.groups = await api(`/groups?teacherId=${state.teacher.id}`);
  render.groupsList(state.groups, state.activeGroupId, selectGroup);
  if (state.groups.length > 0) {
    const targetId = state.groups.some((g) => g.id === state.activeGroupId)
      ? state.activeGroupId
      : state.groups[0].id;
    await selectGroup(targetId);
  } else {
    el("noGroupSelected").classList.remove("hidden");
    el("groupWorkspace").classList.add("hidden");
  }
}

async function deleteStudentFromGroup(studentId, studentName) {
  const label = studentName ? `«${studentName}»` : "участника";
  if (!confirm(`Удалить ${label} из группы?`)) return;
  try {
    await api(`/groups/${state.activeGroupId}/students/${studentId}`, { method: "DELETE" });
    closeModal("studentCardModal");
    await loadGroups();
  } catch (err) {
    alert(`Не удалось удалить участника: ${err.message}`);
  }
}

function setLocalMark(studentId, assignmentId, patch) {
  if (!state.board) return;
  if (!state.board.assignmentMarks) state.board.assignmentMarks = {};
  if (!state.board.assignmentMarks[studentId]) state.board.assignmentMarks[studentId] = {};
  const prev = state.board.assignmentMarks[studentId][assignmentId] || {
    theoryPassed: false,
    practicePassed: false,
    attended: false,
    grade: null
  };
  state.board.assignmentMarks[studentId][assignmentId] = { ...prev, ...patch };
}

async function applyAttendanceCheck(sessionId, assignmentId, studentId, present) {
  if (assignmentId > 0) {
    const cur = state.board?.assignmentMarks?.[studentId]?.[assignmentId] || {
      theoryPassed: false,
      practicePassed: false,
      attended: false,
      grade: null
    };
    const theoryPassed = Boolean(cur.theoryPassed);
    const practicePassed = Boolean(cur.practicePassed);
    setLocalMark(studentId, assignmentId, { attended: present });
    render.matrix(state.board, getMatrixCallbacks());

    await api(`/assignments/${assignmentId}/marks`, {
      method: "POST",
      body: JSON.stringify({
        studentId,
        theoryPassed,
        practicePassed,
        attended: present,
        grade: cur.grade ?? null
      })
    });
  } else if (sessionId > 0) {
    if (!state.board.attendance) state.board.attendance = {};
    if (!state.board.attendance[studentId]) state.board.attendance[studentId] = {};
    state.board.attendance[studentId][sessionId] = present;
    render.matrix(state.board, getMatrixCallbacks());

    await api(`/sessions/${sessionId}/attendance`, {
      method: "POST",
      body: JSON.stringify({ studentId, present })
    });
  }
}

function getMatrixCallbacks() {
  return {
    onStudentClick: openStudentCard,
    onDeleteStudent: deleteStudentFromGroup,
    onDeleteAssignment: async (assignmentId) => {
      if (!confirm("Удалить работу и все отметки по ней?")) return;
      try {
        await api(`/assignments/${assignmentId}`, { method: "DELETE" });
        await selectGroup(state.activeGroupId);
      } catch (err) {
        alert(`Не удалось удалить работу: ${err.message}`);
      }
    },
    onAttendanceToggle: async (sessionId, assignmentId, studentId, present) => {
      try {
        await applyAttendanceCheck(sessionId, assignmentId, studentId, present);
      } catch (err) {
        alert(`Не удалось обновить посещаемость: ${err.message}`);
        await selectGroup(state.activeGroupId);
      }
    },
    onWorkToggle: async (assignmentId, studentId, part, checked) => {
      const cur = state.board?.assignmentMarks?.[studentId]?.[assignmentId] || {
        theoryPassed: false,
        practicePassed: false,
        attended: false,
        grade: null
      };
      const theoryPassed = part === "THEORY" ? checked : Boolean(cur.theoryPassed);
      const practicePassed = part === "PRACTICE" ? checked : Boolean(cur.practicePassed);
      const anyPassed = theoryPassed || practicePassed;
      const keepAttended = Boolean(cur.attended);

      setLocalMark(studentId, assignmentId, {
        theoryPassed,
        practicePassed,
        attended: keepAttended,
        grade: anyPassed ? (cur.grade ?? 5) : null
      });
      render.matrix(state.board, getMatrixCallbacks());

      try {
        await api(`/assignments/${assignmentId}/marks`, {
          method: "POST",
          body: JSON.stringify({
            studentId,
            theoryPassed,
            practicePassed,
            attended: keepAttended,
            grade: anyPassed ? (cur.grade ?? 5) : null
          })
        });
      } catch (err) {
        alert(`Не удалось сохранить отметку по работе: ${err.message}`);
        await selectGroup(state.activeGroupId);
      }
    }
  };
}

async function selectGroup(groupId) {
  state.activeGroupId = groupId;
  render.groupsList(state.groups, state.activeGroupId, selectGroup);
  const board = await api(`/groups/${groupId}/board`);
  state.board = board;

  el("noGroupSelected").classList.add("hidden");
  el("groupWorkspace").classList.remove("hidden");
  el("activeGroupTitle").textContent = `Группа ${board.group.name}`;
  ensureDeleteGroupButton();
  el("activeGroupMeta").textContent =
    `Студентов: ${board.students.length} · Занятий: ${board.sessions.length} · Работ: ${board.assignments.length}`;

  render.sessionSelect(board.sessions, board.assignments);
  render.matrix(board, getMatrixCallbacks());
  applyPassLabels();
}

el("openAddGroupBtn").addEventListener("click", () => {
  el("newGroupName").value = "";
  el("newGroupStudentsText").value = "";
  updateGroupPreview();
  openModal("groupModal");
});
el("newGroupStudentsText").addEventListener("input", updateGroupPreview);

function updateGroupPreview() {
  const lines = el("newGroupStudentsText").value.split(/\r?\n/).map((s) => s.trim()).filter(Boolean);
  el("previewCount").textContent = lines.length;
  el("studentsPreviewList").innerHTML = lines.map((n) => `<li>${escapeHtml(n)}</li>`).join("");
}

el("createGroupForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  try {
    const created = await api("/groups", {
      method: "POST",
      body: JSON.stringify({
        teacherId: state.teacher.id,
        name: el("newGroupName").value.trim(),
        studentsText: el("newGroupStudentsText").value
      })
    });
    closeModal("groupModal");
    state.activeGroupId = created.id;
    await loadGroups();
  } catch (err) {
    alert(err.message);
  }
});

el("openAddStudentBtn").addEventListener("click", () => {
  el("manualStudentName").value = "";
  openModal("studentModal");
});
el("addStudentForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  try {
    await api(`/groups/${state.activeGroupId}/students`, {
      method: "POST",
      body: JSON.stringify({ fullName: el("manualStudentName").value.trim() })
    });
    closeModal("studentModal");
    await loadGroups();
  } catch (err) {
    alert(err.message);
  }
});

el("openSessionBtn").addEventListener("click", () => {
  el("sessionDateInput").value = new Date().toISOString().slice(0, 10);
  el("sessionSplitModeInput").value = "BOTH";
  el("sessionTitleInput").value = "";
  openModal("sessionModal");
});
el("createSessionForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  try {
    await api(`/groups/${state.activeGroupId}/sessions`, {
      method: "POST",
      body: JSON.stringify({
        sessionDate: el("sessionDateInput").value,
        sessionType: el("sessionTypeInput").value,
        splitMode: el("sessionSplitModeInput").value,
        title: el("sessionTitleInput").value.trim()
      })
    });
    closeModal("sessionModal");
    await selectGroup(state.activeGroupId);
  } catch (err) {
    alert(err.message);
  }
});

el("openAddLabBtn").addEventListener("click", () => openAssignmentModal("LAB"));
el("openAddPracticeBtn").addEventListener("click", () => openAssignmentModal("PRACTICE"));

function ensureAssignmentDateInput() {
  if (el("assignmentDateInput")) return el("assignmentDateInput");
  const titleInp = el("assignmentTitleInput");
  if (!titleInp) return null;
  const wrap = document.createElement("div");
  wrap.className = "field";
  wrap.innerHTML = `<label for="assignmentDateInput">Дата занятия</label><input id="assignmentDateInput" type="date" />`;
  titleInp.parentElement.insertAdjacentElement("afterend", wrap);
  return el("assignmentDateInput");
}

function openAssignmentModal(workType) {
  el("assignmentTypeInput").value = workType;
  el("assignmentModalTitle").textContent =
    workType === "LAB" ? "Добавить лабораторную работу" : "Добавить практическую работу";
  el("assignmentNumberInput").value = 1;
  el("assignmentTitleInput").value = "";
  const dateInp = ensureAssignmentDateInput();
  if (dateInp) dateInp.value = new Date().toISOString().slice(0, 10);
  el("assignmentFileInput").value = "";
  el("checkModeSelect").value = "BOTH";
  openModal("assignmentModal");
}

el("createAssignmentForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  try {
    const fileInput = el("assignmentFileInput");
    let attachmentName = null;
    let attachmentBase64 = null;

    if (fileInput.files && fileInput.files[0]) {
      const file = fileInput.files[0];
      attachmentName = file.name;
      attachmentBase64 = await readFileAsBase64(file);
    }

    const checkMode = el("checkModeSelect").value;
    const sessionDate = ensureAssignmentDateInput()?.value || new Date().toISOString().slice(0, 10);
    await api(`/groups/${state.activeGroupId}/assignments`, {
      method: "POST",
      body: JSON.stringify({
        workType: el("assignmentTypeInput").value,
        workNumber: Number(el("assignmentNumberInput").value),
        title: el("assignmentTitleInput").value.trim(),
        sessionDate,
        checkMode,
        splitTheoryPractice: checkMode === "BOTH",
        attachmentName,
        attachmentBase64
      })
    });
    closeModal("assignmentModal");
    await selectGroup(state.activeGroupId);
  } catch (err) {
    alert(err.message);
  }
});

function readFileAsBase64(file) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result || ""));
    reader.onerror = reject;
    reader.readAsDataURL(file);
  });
}

el("scanSessionSelect")?.addEventListener("change", () => {
  if (state.board) {
    render.matrix(state.board, getMatrixCallbacks());
  }
});

function resolveStudentFromScan(rawCard, apiResponse) {
  if (apiResponse?.studentId) {
    return Number(apiResponse.studentId);
  }
  const needle = String(rawCard || "").trim().toLowerCase();
  const students = state.board?.students || [];
  if (!needle || students.length === 0) return null;

  const byCard = students.find((s) => String(s.cardId || "").trim().toLowerCase() === needle);
  return byCard ? Number(byCard.id) : null;
}

el("scanCardForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const cardInput = el("scanCardInput");
  const rawCard = String(cardInput.value || "").trim();
  cardInput.value = "";
  cardInput.focus();

  const feedback = el("scanFeedback");
  feedback.classList.remove("hidden");

  if (!rawCard) {
    feedback.className = "scan-box err";
    feedback.textContent = "Введите или приложите ID пропуска";
    return;
  }

  const selectedTarget = el("scanSessionSelect")?.value || "";
  const [targetType, targetIdRaw] = selectedTarget.split(":");
  const targetId = targetIdRaw ? Number(targetIdRaw) : null;

  const sessionId = targetType === "session" ? targetId : null;
  const assignmentId = targetType === "assignment" ? targetId : null;

  try {
    const res = await api("/attendance/scan", {
      method: "POST",
      body: JSON.stringify({
        cardId: rawCard,
        sessionId,
        assignmentId,
        studentId: null
      })
    });

    const stId = resolveStudentFromScan(rawCard, res);

    if (stId) {
      await applyAttendanceCheck(sessionId || 0, assignmentId || 0, stId, true);
      const studentObj = (state.board?.students || []).find((s) => Number(s.id) === stId);
      const label = studentObj?.fullName || res?.message || `ID ${rawCard}`;
      feedback.className = "scan-box ok";
      feedback.textContent = `✓ Отмечено: ${label}`;
      return;
    }

    feedback.className = "scan-box err";
    feedback.textContent = res?.message || `Карта «${rawCard}» не привязана ни к одному ученику`;
  } catch (err) {
    feedback.className = "scan-box err";
    feedback.textContent = err.message;
  }
});

async function openStudentCard(studentId) {
  const s = await api(`/groups/${state.activeGroupId}/students/${studentId}/stats`);
  const stObj = (state.board?.students || []).find((x) => Number(x.id) === Number(studentId));
  const currentCard = stObj?.cardId || "";

  el("studentCardTitle").textContent = s.fullName;

  const diffAtt = (s.attendancePercent - s.groupAttendancePercent).toFixed(1);
  const diffGrade = (s.averageGrade - s.groupAverageGrade).toFixed(2);

  el("studentCardBody").innerHTML = `
    <div class="stats-grid">
      <div class="stat-tile"><div class="stat-label">Лабы сдано</div><div class="stat-val">${s.labsCompleted} / ${s.labsTotal}</div></div>
      <div class="stat-tile"><div class="stat-label">Практики сдано</div><div class="stat-val">${s.practicesCompleted} / ${s.practicesTotal}</div></div>
      <div class="stat-tile"><div class="stat-label">Средний балл</div><div class="stat-val">${s.averageGrade.toFixed(2)}</div></div>
      <div class="stat-tile"><div class="stat-label">Посещаемость</div><div class="stat-val">${s.attendancePercent.toFixed(1)}%</div></div>
    </div>
    <div class="card" style="margin-top: 12px;">
      <label for="bindStudentCardInput"><strong>Привязка карты ученика</strong></label>
      <div style="display: flex; gap: 8px; margin-top: 8px;">
        <input id="bindStudentCardInput" type="text" value="${escapeHtml(currentCard)}" placeholder="Приложите или введите ID карты" style="flex: 1;" />
        <button type="button" id="bindStudentCardBtn" class="btn-primary">Привязать карту</button>
      </div>
      <div id="bindCardStatus" class="subtitle" style="margin-top: 6px;">${currentCard ? `Текущая карта: <strong>${escapeHtml(currentCard)}</strong>` : "Карта пока не привязана"}</div>
    </div>
    <div class="card" style="margin-top: 12px;">
      <div><strong>Сравнение со средним по группе (${escapeHtml(s.groupName)}):</strong></div>
      <div class="subtitle">Посещаемость группы: <strong>${s.groupAttendancePercent.toFixed(1)}%</strong> (${diffAtt >= 0 ? "+" : ""}${diffAtt}%)</div>
      <div class="subtitle">Средний балл группы: <strong>${s.groupAverageGrade.toFixed(2)}</strong> (${diffGrade >= 0 ? "+" : ""}${diffGrade})</div>
    </div>
    <div style="margin-top: 14px; display: flex; justify-content: flex-end;">
      <button type="button" id="modalDeleteStudentBtn" class="btn-danger">Удалить ученика из группы</button>
    </div>
  `;

  const bindInput = el("bindStudentCardInput");
  const bindBtn = el("bindStudentCardBtn");
  const bindStatus = el("bindCardStatus");

  const doBindCard = async () => {
    const rawCard = String(bindInput?.value || "").trim();
    if (!rawCard) {
      if (bindStatus) bindStatus.textContent = "Введите или приложите ID карты";
      return;
    }
    try {
      const res = await api("/attendance/scan", {
        method: "POST",
        body: JSON.stringify({
          cardId: rawCard,
          studentId: Number(studentId)
        })
      });
      if (bindStatus) {
        bindStatus.innerHTML = `Карта привязана: <strong>${escapeHtml(rawCard)}</strong>`;
      }
      if (state.activeGroupId) {
        await selectGroup(state.activeGroupId);
      }
      alert(res?.message || `Карта ${rawCard} привязана к ученику ${s.fullName}`);
    } catch (err) {
      if (bindStatus) bindStatus.textContent = `Ошибка: ${err.message}`;
    }
  };

  bindBtn?.addEventListener("click", doBindCard);
  bindInput?.addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      e.preventDefault();
      doBindCard();
    }
  });

  el("modalDeleteStudentBtn")?.addEventListener("click", () => {
    deleteStudentFromGroup(studentId, s.fullName);
  });

  openModal("studentCardModal");
  setTimeout(() => bindInput?.focus(), 50);
}

el("openGroupStatsBtn").addEventListener("click", async () => {
  const g = await api(`/groups/${state.activeGroupId}/stats`);
  el("groupStatsTitle").textContent = `Статистика группы ${g.groupName}`;

  const rowsHtml = g.students.map((st, i) => `
    <tr>
      <td>${i + 1}</td>
      <td class="left">${escapeHtml(st.fullName)}</td>
      <td>${st.labsCompleted}/${st.labsTotal}</td>
      <td>${st.practicesCompleted}/${st.practicesTotal}</td>
      <td>${st.attendancePercent.toFixed(1)}%</td>
      <td>${st.averageGrade.toFixed(2)}</td>
    </tr>
  `).join("");

  el("groupStatsBody").innerHTML = `
    <div class="stats-grid">
      <div class="stat-tile"><div class="stat-label">Студентов</div><div class="stat-val">${g.totalStudents}</div></div>
      <div class="stat-tile"><div class="stat-label">Занятий</div><div class="stat-val">${g.totalSessions}</div></div>
      <div class="stat-tile"><div class="stat-label">Посещаемость группы</div><div class="stat-val">${g.groupAttendancePercent.toFixed(1)}%</div></div>
      <div class="stat-tile"><div class="stat-label">Средний балл группы</div><div class="stat-val">${g.groupAverageGrade.toFixed(2)}</div></div>
    </div>
    <div class="table-scroll">
      <table class="matrix-table">
        <thead>
          <tr><th>№</th><th class="left">Студент</th><th>Лабы</th><th>Практики</th><th>Посещаемость</th><th>Ср. балл</th></tr>
        </thead>
        <tbody>${rowsHtml}</tbody>
      </table>
    </div>
  `;
  openModal("groupStatsModal");
});

el("exportCsvBtn").addEventListener("click", () => downloadExport("csv", `group_${state.activeGroupId}.csv`));
el("exportXlsxBtn").addEventListener("click", () => downloadExport("xlsx", `group_${state.activeGroupId}.xlsx`));

async function downloadExport(format, fileName) {
  const blob = await api(`/groups/${state.activeGroupId}/export/${format}`);
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = fileName;
  document.body.appendChild(a);
  a.click();
  a.remove();
  URL.revokeObjectURL(url);
}

function openModal(id) { el(id).classList.remove("hidden"); }
function closeModal(id) { el(id).classList.add("hidden"); }

document.querySelectorAll("[data-close]").forEach((btn) => {
  btn.addEventListener("click", () => closeModal(btn.dataset.close));
});

document.querySelectorAll(".modal").forEach((modal) => {
  modal.addEventListener("click", (e) => {
    if (e.target === modal) closeModal(modal.id);
  });
});

document.addEventListener("keydown", (e) => {
  if (e.key === "Escape") {
    document.querySelectorAll(".modal:not(.hidden)").forEach((m) => closeModal(m.id));
  }
});