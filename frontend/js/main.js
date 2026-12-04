const el = (id) => document.getElementById(id);

function getApiBaseUrl() {
  if (typeof API_BASE_URL === "string" && API_BASE_URL.trim()) {
    return API_BASE_URL.trim().replace(/\/+$/, "");
  }
  if (window.location.port === "8080") {
    return "";
  }
  return "http://localhost:8080";
}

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

// Отдельное окошко под отметкой по пропуску для просмотра/скачивания файла выбранной работы
function ensureAttachmentBox() {
  let box = el("workAttachmentBox");
  if (box) return box;

  const scanSelect = el("scanSessionSelect");
  const anchorCard = scanSelect?.closest(".card") || el("scanCardForm")?.closest(".card");
  if (!anchorCard || !anchorCard.parentElement) return null;

  box = document.createElement("div");
  box.id = "workAttachmentBox";
  box.className = "card attachment-box";
  box.innerHTML = `
    <div class="section-head" style="margin-bottom: 8px;">
      <h3>Файл выбранной работы</h3>
    </div>
    <div id="workAttachmentContent" class="subtitle">Выберите работу для просмотра прикреплённого файла</div>
  `;
  anchorCard.insertAdjacentElement("afterend", box);
  return box;
}

function updateAttachmentBox(board) {
  const box = ensureAttachmentBox();
  const content = el("workAttachmentContent");
  if (!box || !content) return;

  const assignments = board?.assignments || [];
  const selVal = el("scanSessionSelect")?.value || "";

  let chosenWork = null;
  if (selVal.startsWith("assignment:")) {
    const aid = Number(selVal.slice("assignment:".length));
    chosenWork = assignments.find((w) => Number(w.id) === aid) || null;
  } else if (assignments.length > 0) {
    chosenWork = assignments[0];
  }

  if (!chosenWork) {
    content.innerHTML = `<span class="subtitle">Нет добавленных работ с файлами</span>`;
    return;
  }

  const prefix = chosenWork.workType === "LAB" ? "Лаба" : "Практика";
  const workLabel = `${prefix} №${chosenWork.workNumber}${chosenWork.title ? `: ${chosenWork.title}` : ""}`;
  const fileName = chosenWork.attachmentName ? String(chosenWork.attachmentName).trim() : "";
  const fileData = chosenWork.attachmentBase64 ? String(chosenWork.attachmentBase64).trim() : "";

  if (!fileName && !fileData) {
    content.innerHTML = `
      <div><strong>${escapeHtml(workLabel)}</strong></div>
      <div class="subtitle" style="margin-top: 4px;">К этой работе файл не прикреплён</div>
    `;
    return;
  }

  const safeName = fileName || `work_${chosenWork.id}_attachment`;
  const downloadHref = fileData ? fileData : "#";

  content.innerHTML = `
    <div class="attachment-work-title">${escapeHtml(workLabel)}</div>
    <div class="attachment-file-row">
      <span class="attachment-file-name" title="${escapeHtml(safeName)}">📎 ${escapeHtml(safeName)}</span>
      ${fileData
        ? `<a class="btn btn-sm btn-secondary" href="${downloadHref}" download="${escapeHtml(safeName)}">Скачать / открыть</a>`
        : `<span class="hint">Файл записан как: ${escapeHtml(safeName)}</span>`
      }
    </div>
  `;
}

function ensureDeleteGroupButton() {
  if (el("deleteActiveGroupBtn")) return el("deleteActiveGroupBtn");
  const titleNode = el("activeGroupTitle");
  if (!titleNode || !titleNode.parentElement) return null;

  const btn = document.createElement("button");
  btn.id = "deleteActiveGroupBtn";
  btn.type = "button";
  btn.className = "btn btn-sm btn-danger";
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

function calcCombinedGrade(tGrade, pGrade) {
  const nums = [tGrade, pGrade].filter((v) => v != null && Number.isFinite(Number(v)));
  if (nums.length === 0) return null;
  const sum = nums.reduce((acc, v) => acc + Number(v), 0);
  return Math.round(sum / nums.length);
}

function isWorkPassedWithGrades(work, mark) {
  if (!mark) return false;
  const mode = String(work.checkMode || (work.splitTheoryPractice === false ? "SINGLE" : "BOTH")).toUpperCase();
  const tPass = Boolean(mark.theoryPassed);
  const pPass = Boolean(mark.practicePassed);

  const passedByCheck = mode === "THEORY_ONLY"
    ? tPass
    : mode === "PRACTICE_ONLY"
      ? pPass
      : mode === "SINGLE"
        ? (tPass || pPass)
        : (tPass && pPass);

  if (!passedByCheck) return false;
  if (!work.enableGrades) return true;

  const tg = mark.theoryGrade != null ? Number(mark.theoryGrade) : null;
  const pg = mark.practiceGrade != null ? Number(mark.practiceGrade) : null;
  const g = mark.grade != null ? Number(mark.grade) : null;

  if (tg == null && pg == null && g == null) return true;

  if (mode === "THEORY_ONLY") return tg != null ? tg >= 3 : (g == null || g >= 3);
  if (mode === "PRACTICE_ONLY") return pg != null ? pg >= 3 : (g == null || g >= 3);
  if (mode === "SINGLE") {
    const val = tg ?? pg ?? g;
    return val == null || val >= 3;
  }

  const tOk = tg == null || tg >= 3;
  const pOk = pg == null || pg >= 3;
  const gOk = g == null || g >= 3;
  return (tg != null || pg != null) ? (tOk && pOk) : gOk;
}

function computeLocalStudentStats(board, studentId) {
  const assignments = board?.assignments || [];
  const sessions = (board?.sessions || []).filter(
    (s) => !String(s.title || "").toLowerCase().includes("проверка")
  );
  const marksMap = board?.assignmentMarks?.[studentId] || {};
  const attMap = board?.attendance?.[studentId] || {};

  const labs = assignments.filter((w) => String(w.workType || "LAB").toUpperCase() !== "PRACTICE");
  const pracs = assignments.filter((w) => String(w.workType || "").toUpperCase() === "PRACTICE");

  const labsCompleted = labs.filter((w) => isWorkPassedWithGrades(w, marksMap[w.id])).length;
  const practicesCompleted = pracs.filter((w) => isWorkPassedWithGrades(w, marksMap[w.id])).length;

  const totalUnits = sessions.length + assignments.length;
  const presSess = sessions.filter((s) => Boolean(attMap[s.id])).length;
  const presWork = assignments.filter((w) => Boolean(marksMap[w.id]?.attended)).length;
  const attendancePercent = totalUnits > 0 ? ((presSess + presWork) * 100) / totalUnits : 0;

  const gradeValues = [];
  for (const w of assignments) {
    const m = marksMap[w.id];
    if (!m) continue;
    const tg = m.theoryGrade != null ? Number(m.theoryGrade) : null;
    const pg = m.practiceGrade != null ? Number(m.practiceGrade) : null;
    const g = m.grade != null ? Number(m.grade) : null;
    if (tg != null || pg != null) {
      if (tg != null) gradeValues.push(tg);
      if (pg != null) gradeValues.push(pg);
    } else if (g != null) {
      gradeValues.push(g);
    }
  }
  const averageGrade = gradeValues.length > 0
    ? gradeValues.reduce((a, b) => a + b, 0) / gradeValues.length
    : 0;

  return {
    labsCompleted,
    labsTotal: labs.length,
    practicesCompleted,
    practicesTotal: pracs.length,
    attendancePercent,
    averageGrade
  };
}

function setLocalMark(studentId, assignmentId, patch) {
  if (!state.board) return;
  if (!state.board.assignmentMarks) state.board.assignmentMarks = {};
  if (!state.board.assignmentMarks[studentId]) state.board.assignmentMarks[studentId] = {};
  const prev = state.board.assignmentMarks[studentId][assignmentId] || {
    theoryPassed: false,
    practicePassed: false,
    attended: false,
    theoryGrade: null,
    practiceGrade: null,
    grade: null
  };
  state.board.assignmentMarks[studentId][assignmentId] = { ...prev, ...patch };
}

async function persistAssignmentMark(assignmentId, studentId, nextObj) {
  const combined = calcCombinedGrade(nextObj.theoryGrade, nextObj.practiceGrade);
  await api(`/assignments/${assignmentId}/marks`, {
    method: "POST",
    body: JSON.stringify({
      studentId,
      theoryPassed: Boolean(nextObj.theoryPassed),
      practicePassed: Boolean(nextObj.practicePassed),
      attended: Boolean(nextObj.attended),
      theoryGrade: nextObj.theoryGrade ?? null,
      practiceGrade: nextObj.practiceGrade ?? null,
      grade: combined
    })
  });
}

async function applyAttendanceCheck(sessionId, assignmentId, studentId, present) {
  if (assignmentId > 0) {
    const cur = state.board?.assignmentMarks?.[studentId]?.[assignmentId] || {
      theoryPassed: false,
      practicePassed: false,
      attended: false,
      theoryGrade: null,
      practiceGrade: null,
      grade: null
    };
    const updated = { ...cur, attended: present };
    setLocalMark(studentId, assignmentId, updated);
    render.matrix(state.board, getMatrixCallbacks());
    await persistAssignmentMark(assignmentId, studentId, updated);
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
        theoryGrade: null,
        practiceGrade: null,
        grade: null
      };
      const theoryPassed = part === "THEORY" ? checked : Boolean(cur.theoryPassed);
      const practicePassed = part === "PRACTICE" ? checked : Boolean(cur.practicePassed);
      const updated = {
        ...cur,
        theoryPassed,
        practicePassed,
        attended: Boolean(cur.attended)
      };

      setLocalMark(studentId, assignmentId, updated);
      render.matrix(state.board, getMatrixCallbacks());

      try {
        await persistAssignmentMark(assignmentId, studentId, updated);
      } catch (err) {
        alert(`Не удалось сохранить отметку по работе: ${err.message}`);
        await selectGroup(state.activeGroupId);
      }
    },
    onGradeChange: async (assignmentId, studentId, part, gradeVal) => {
      const cur = state.board?.assignmentMarks?.[studentId]?.[assignmentId] || {
        theoryPassed: false,
        practicePassed: false,
        attended: false,
        theoryGrade: null,
        practiceGrade: null,
        grade: null
      };
      const updated = {
        ...cur,
        theoryGrade: part === "THEORY" ? gradeVal : (cur.theoryGrade ?? null),
        practiceGrade: part === "PRACTICE" ? gradeVal : (cur.practiceGrade ?? null)
      };
      updated.grade = calcCombinedGrade(updated.theoryGrade, updated.practiceGrade);

      setLocalMark(studentId, assignmentId, updated);
      render.matrix(state.board, getMatrixCallbacks());

      try {
        await persistAssignmentMark(assignmentId, studentId, updated);
      } catch (err) {
        alert(`Не удалось сохранить оценку: ${err.message}`);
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
  updateAttachmentBox(board);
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
  wrap.innerHTML = `<label for="assignmentDateInput">Дата занятия<input id="assignmentDateInput" type="date" /></label>`;
  titleInp.parentElement.insertAdjacentElement("afterend", wrap);
  return el("assignmentDateInput");
}

function ensureAssignmentExtrasInModal() {
  const modeSel = el("checkModeSelect");
  if (!modeSel) return;

  if (modeSel.querySelector('option[value="THEORY_ONLY"]') == null) {
    const optT = document.createElement("option");
    optT.value = "THEORY_ONLY";
    optT.textContent = "Только теория (одна галочка)";
    modeSel.appendChild(optT);
  }
  if (modeSel.querySelector('option[value="PRACTICE_ONLY"]') == null) {
    const optP = document.createElement("option");
    optP.value = "PRACTICE_ONLY";
    optP.textContent = "Только практика (одна галочка)";
    modeSel.appendChild(optP);
  }

  if (!el("enableGradesCheckbox")) {
    const wrap = document.createElement("div");
    wrap.className = "field";
    wrap.style.marginTop = "8px";
    wrap.innerHTML = `
      <label class="inline-check-label">
        <input id="enableGradesCheckbox" type="checkbox" style="width: auto;" />
        <span>Отдельный пункт: добавить оценки (2–5) за теорию и практику (по желанию)</span>
      </label>
    `;
    modeSel.closest(".field")?.insertAdjacentElement("afterend", wrap)
      || modeSel.insertAdjacentElement("afterend", wrap);
  }
}

function openAssignmentModal(workType) {
  ensureAssignmentExtrasInModal();
  el("assignmentTypeInput").value = workType;
  el("assignmentModalTitle").textContent =
    workType === "LAB" ? "Добавить лабораторную работу" : "Добавить практическую работу";
  el("assignmentNumberInput").value = 1;
  el("assignmentTitleInput").value = "";
  const dateInp = ensureAssignmentDateInput();
  if (dateInp) dateInp.value = new Date().toISOString().slice(0, 10);
  el("assignmentFileInput").value = "";
  el("checkModeSelect").value = "BOTH";
  if (el("enableGradesCheckbox")) {
    el("enableGradesCheckbox").checked = false;
  }
  openModal("assignmentModal");
}

el("createAssignmentForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  try {
    ensureAssignmentExtrasInModal();
    const fileInput = el("assignmentFileInput");
    let attachmentName = null;
    let attachmentBase64 = null;

    if (fileInput.files && fileInput.files[0]) {
      const file = fileInput.files[0];
      attachmentName = file.name;
      attachmentBase64 = await readFileAsBase64(file);
    }

    const checkMode = el("checkModeSelect").value;
    const enableGrades = Boolean(el("enableGradesCheckbox")?.checked);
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
        enableGrades,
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
    updateAttachmentBox(state.board);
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

  const localStats = state.board ? computeLocalStudentStats(state.board, Number(studentId)) : null;
  const labsDone = localStats ? localStats.labsCompleted : s.labsCompleted;
  const labsTotal = localStats ? localStats.labsTotal : s.labsTotal;
  const pracsDone = localStats ? localStats.practicesCompleted : s.practicesCompleted;
  const pracsTotal = localStats ? localStats.practicesTotal : s.practicesTotal;
  const avgGrade = localStats ? localStats.averageGrade : s.averageGrade;
  const attPct = localStats ? localStats.attendancePercent : s.attendancePercent;

  el("studentCardTitle").textContent = s.fullName;

  const diffAtt = (attPct - s.groupAttendancePercent).toFixed(1);
  const diffGrade = (avgGrade - s.groupAverageGrade).toFixed(2);

  el("studentCardBody").innerHTML = `
    <div class="stats-grid">
      <div class="stat-tile"><div class="stat-label">Лабы сдано</div><div class="stat-val">${labsDone} / ${labsTotal}</div></div>
      <div class="stat-tile"><div class="stat-label">Практики сдано</div><div class="stat-val">${pracsDone} / ${pracsTotal}</div></div>
      <div class="stat-tile"><div class="stat-label">Средний балл</div><div class="stat-val">${avgGrade.toFixed(2)}</div></div>
      <div class="stat-tile"><div class="stat-label">Посещаемость</div><div class="stat-val">${attPct.toFixed(1)}%</div></div>
    </div>
    <div class="card" style="margin-top: 12px;">
      <label for="bindStudentCardInput"><strong>Привязка карты ученика</strong></label>
      <div style="display: flex; gap: 8px; margin-top: 8px;">
        <input id="bindStudentCardInput" type="text" value="${escapeHtml(currentCard)}" placeholder="Приложите или введите ID карты" style="flex: 1;" />
        <button type="button" id="bindStudentCardBtn" class="btn btn-primary">Привязать карту</button>
      </div>
      <div id="bindCardStatus" class="subtitle" style="margin-top: 6px;">${currentCard ? `Текущая карта: <strong>${escapeHtml(currentCard)}</strong>` : "Карта пока не привязана"}</div>
    </div>
    <div class="card" style="margin-top: 12px;">
      <div><strong>Сравнение со средним по группе (${escapeHtml(s.groupName)}):</strong></div>
      <div class="subtitle">Посещаемость группы: <strong>${s.groupAttendancePercent.toFixed(1)}%</strong> (${diffAtt >= 0 ? "+" : ""}${diffAtt}%)</div>
      <div class="subtitle">Средний балл группы: <strong>${s.groupAverageGrade.toFixed(2)}</strong> (${diffGrade >= 0 ? "+" : ""}${diffGrade})</div>
    </div>
    <div style="margin-top: 14px; display: flex; justify-content: flex-end;">
      <button type="button" id="modalDeleteStudentBtn" class="btn btn-danger">Удалить ученика из группы</button>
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

// Увеличенный SVG-график столбцов
function buildSvgColumnChartHtml(title, series, colorHex) {
  if (!series || series.length === 0) {
    return `<div class="chart-card chart-card-lg"><div class="chart-title">${escapeHtml(title)}</div><div class="subtitle">Нет данных</div></div>`;
  }
  const n = series.length;
  const width = Math.max(460, n * 68 + 64);
  const height = 280;
  const padLeft = 42;
  const padRight = 18;
  const padTop = 28;
  const padBottom = 46;
  const plotW = width - padLeft - padRight;
  const plotH = height - padTop - padBottom;
  const slotW = plotW / n;
  const barW = Math.min(38, Math.max(18, slotW * 0.58));

  const gridLines = [0, 25, 50, 75, 100].map((tick) => {
    const y = padTop + plotH - (tick / 100) * plotH;
    return `
      <line x1="${padLeft}" y1="${y.toFixed(1)}" x2="${width - padRight}" y2="${y.toFixed(1)}" stroke="#d1e5d9" stroke-dasharray="3,3" stroke-width="1" />
      <text x="${padLeft - 8}" y="${(y + 4).toFixed(1)}" text-anchor="end" font-size="11" fill="#315944">${tick}%</text>
    `;
  }).join("");

  const barsSvg = series.map((item, idx) => {
    const pct = Math.max(0, Math.min(100, Number(item.percent) || 0));
    const bh = (pct / 100) * plotH;
    const x = padLeft + idx * slotW + (slotW - barW) / 2;
    const y = padTop + plotH - bh;
    const shortLabel = item.label.split(/\s+/)[0] || item.label;
    return `
      <g>
        <rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${barW.toFixed(1)}" height="${bh.toFixed(1)}" rx="5" fill="${colorHex}" />
        <text x="${(x + barW / 2).toFixed(1)}" y="${Math.max(15, y - 6).toFixed(1)}" text-anchor="middle" font-size="11" font-weight="700" fill="#0b2216">${pct.toFixed(0)}%</text>
        <text x="${(x + barW / 2).toFixed(1)}" y="${height - 14}" text-anchor="middle" font-size="11" fill="#315944">${escapeHtml(shortLabel.slice(0, 11))}</text>
      </g>
    `;
  }).join("");

  return `
    <div class="chart-card chart-card-lg">
      <div class="chart-title">${escapeHtml(title)}</div>
      <div class="svg-chart-wrap">
        <svg viewBox="0 0 ${width} ${height}" width="100%" height="${height}" role="img" aria-label="${escapeHtml(title)}">
          ${gridLines}
          <line x1="${padLeft}" y1="${padTop + plotH}" x2="${width - padRight}" y2="${padTop + plotH}" stroke="#72a686" stroke-width="1.4" />
          ${barsSvg}
        </svg>
      </div>
    </div>
  `;
}

function buildBarChartHtml(title, items, colorCss) {
  if (!items || items.length === 0) {
    return `<div class="chart-card"><div class="chart-title">${escapeHtml(title)}</div><div class="subtitle">Нет данных для построения графика</div></div>`;
  }
  const bars = items.map((it) => {
    const pct = Math.max(0, Math.min(100, Number(it.percent) || 0));
    const shortName = it.label.split(/\s+/).slice(0, 2).join(" ");
    return `
      <div class="chart-row">
        <div class="chart-label" title="${escapeHtml(it.label)}">${escapeHtml(shortName)}</div>
        <div class="chart-track">
          <div class="chart-fill" style="width: ${pct.toFixed(1)}%; background: ${colorCss};"></div>
        </div>
        <div class="chart-val">${escapeHtml(it.display)}</div>
      </div>
    `;
  }).join("");
  return `
    <div class="chart-card">
      <div class="chart-title">${escapeHtml(title)}</div>
      <div class="chart-list">${bars}</div>
    </div>
  `;
}

el("openGroupStatsBtn").addEventListener("click", async () => {
  const g = await api(`/groups/${state.activeGroupId}/stats`);
  el("groupStatsTitle").textContent = `Статистика группы ${g.groupName}`;

  const successSeries = g.students.map((st) => {
    const done = st.labsCompleted + st.practicesCompleted;
    const total = st.labsTotal + st.practicesTotal;
    const pct = total > 0 ? (done * 100) / total : 0;
    return {
      label: st.fullName,
      percent: pct,
      display: `${pct.toFixed(0)}% (${done}/${total})`
    };
  });

  const attSeries = g.students.map((st) => ({
    label: st.fullName,
    percent: st.attendancePercent,
    display: `${st.attendancePercent.toFixed(1)}%`
  }));

  const topChartsHtml = `
    <div class="charts-grid charts-grid-lg">
      ${buildSvgColumnChartHtml("График успешности студентов (выполнение работ с учётом оценок)", successSeries, "#15803d")}
      ${buildSvgColumnChartHtml("График посещаемости студентов (%)", attSeries, "#f472b6")}
    </div>
  `;

  const barCardsHtml = `
    <div class="charts-grid">
      ${buildBarChartHtml("Шкала успешности по студентам", successSeries, "var(--primary)")}
      ${buildBarChartHtml("Шкала посещаемости по студентам", attSeries, "var(--att-soft-pink)")}
    </div>
  `;

  const rowsHtml = g.students.map((st, i) => {
    const done = st.labsCompleted + st.practicesCompleted;
    const total = st.labsTotal + st.practicesTotal;
    const succPct = total > 0 ? (done * 100 / total).toFixed(1) : "0.0";
    return `
      <tr>
        <td>${i + 1}</td>
        <td class="left">${escapeHtml(st.fullName)}</td>
        <td>${st.labsCompleted}/${st.labsTotal}</td>
        <td>${st.practicesCompleted}/${st.practicesTotal}</td>
        <td>${succPct}%</td>
        <td>${st.attendancePercent.toFixed(1)}%</td>
        <td>${st.averageGrade.toFixed(2)}</td>
      </tr>
    `;
  }).join("");

  el("groupStatsBody").innerHTML = `
    <div class="stats-grid">
      <div class="stat-tile"><div class="stat-label">Студентов</div><div class="stat-val">${g.totalStudents}</div></div>
      <div class="stat-tile"><div class="stat-label">Занятий / работ</div><div class="stat-val">${g.totalSessions}</div></div>
      <div class="stat-tile"><div class="stat-label">Посещаемость группы</div><div class="stat-val">${g.groupAttendancePercent.toFixed(1)}%</div></div>
      <div class="stat-tile"><div class="stat-label">Средний балл группы</div><div class="stat-val">${g.groupAverageGrade.toFixed(2)}</div></div>
    </div>
    ${topChartsHtml}
    ${barCardsHtml}
    <div class="table-scroll" style="margin-top: 14px;">
      <table class="matrix-table">
        <thead>
          <tr><th>№</th><th class="left">Студент</th><th>Лабы</th><th>Практики</th><th>Успешность</th><th>Посещаемость</th><th>Ср. балл</th></tr>
        </thead>
        <tbody>${rowsHtml}</tbody>
      </table>
    </div>
  `;
  openModal("groupStatsModal");
});

el("exportCsvBtn").addEventListener("click", () => downloadExport("csv", `group_${state.activeGroupId}_stats.csv`));
el("exportXlsxBtn").addEventListener("click", () => downloadExport("xlsx", `group_${state.activeGroupId}_stats.xlsx`));

async function downloadExport(format, fileName) {
  try {
    const baseUrl = getApiBaseUrl();
    const resp = await fetch(`${baseUrl}/api/groups/${state.activeGroupId}/export/${format}`);
    if (!resp.ok) {
      throw new Error(`Ошибка экспорта (${resp.status})`);
    }
    const blob = await resp.blob();
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = fileName;
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(url);
  } catch (err) {
    alert(`Не удалось скачать ${format.toUpperCase()}: ${err.message}`);
  }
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