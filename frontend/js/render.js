const render = {
  groupsList(groups, activeGroupId, onSelect) {
    const ul = document.getElementById("groupsList");
    ul.innerHTML = "";
    if (!groups || groups.length === 0) {
      ul.innerHTML = `<li class="hint">Групп пока нет</li>`;
      return;
    }
    for (const g of groups) {
      const li = document.createElement("li");
      li.className = `group-item ${g.id === activeGroupId ? "active" : ""}`;
      li.innerHTML = `<span>${escapeHtml(g.name)}</span><span class="group-count">${g.studentCount} чел.</span>`;
      li.addEventListener("click", () => onSelect(g.id));
      ul.appendChild(li);
    }
  },

  sessionSelect(sessions, assignments = []) {
    const sel = document.getElementById("scanSessionSelect");
    const prevValue = sel.value;
    sel.innerHTML = "";

    const cleanSessions = (sessions || []).filter(
      (s) => !String(s.title || "").toLowerCase().includes("проверка")
    );
    const cleanAssignments = assignments || [];

    if (cleanSessions.length === 0 && cleanAssignments.length === 0) {
      const opt = document.createElement("option");
      opt.value = "";
      opt.textContent = "Добавьте лабораторную работу или занятие";
      sel.appendChild(opt);
      return;
    }

    cleanAssignments.forEach((a) => {
      const title = String(a.title || "").trim();
      const opt = document.createElement("option");
      opt.value = `assignment:${a.id}`;
      const prefix = a.workType === "LAB" ? "Лаба" : "Практика";
      const datePart = a.sessionDate ? `${a.sessionDate} · ` : "";
      opt.textContent = `${datePart}${prefix} №${a.workNumber}${title ? `: ${title}` : ""}`;
      sel.appendChild(opt);
    });

    cleanSessions.forEach((s) => {
      const title = String(s.title || "").trim();
      const opt = document.createElement("option");
      opt.value = `session:${s.id}`;
      opt.textContent = `${s.sessionDate}${title ? ` · ${title}` : ""}`;
      sel.appendChild(opt);
    });

    if (prevValue && [...sel.options].some((o) => o.value === prevValue)) {
      sel.value = prevValue;
    } else if (sel.options.length > 0) {
      sel.selectedIndex = 0;
    }
  },

  matrix(board, callbacks) {
    const table = document.getElementById("journalMatrix");
    const sessions = (board.sessions || []).filter(
      (s) => !String(s.title || "").toLowerCase().includes("проверка")
    );
    const assignments = board.assignments || [];
    const students = board.students || [];

    const selEl = document.getElementById("scanSessionSelect");
    const selVal = selEl?.value || "";

    let activeSessionId = 0;
    let activeAssignmentId = 0;
    let activeLabel = "";

    if (selVal.startsWith("assignment:")) {
      activeAssignmentId = Number(selVal.slice("assignment:".length));
      const w = assignments.find((x) => Number(x.id) === activeAssignmentId);
      if (w) {
        const prefix = w.workType === "LAB" ? "Лаба" : "Практика";
        activeLabel = `${w.sessionDate ? `${w.sessionDate} · ` : ""}${prefix} №${w.workNumber}${w.title ? `: ${w.title}` : ""}`;
      }
    } else if (selVal.startsWith("session:")) {
      activeSessionId = Number(selVal.slice("session:".length));
      const s = sessions.find((x) => Number(x.id) === activeSessionId);
      if (s) {
        activeLabel = `${s.sessionDate}${s.title ? ` · ${s.title}` : ""}`;
      }
    }

    if (!activeAssignmentId && !activeSessionId) {
      if (assignments[0]?.id) {
        activeAssignmentId = Number(assignments[0].id);
        const w = assignments[0];
        const prefix = w.workType === "LAB" ? "Лаба" : "Практика";
        activeLabel = `${w.sessionDate ? `${w.sessionDate} · ` : ""}${prefix} №${w.workNumber}${w.title ? `: ${w.title}` : ""}`;
      } else if (sessions[0]?.id) {
        activeSessionId = Number(sessions[0].id);
        const s = sessions[0];
        activeLabel = `${s.sessionDate}${s.title ? ` · ${s.title}` : ""}`;
      }
    }

    const attHeaderSub = activeLabel ? escapeHtml(activeLabel) : "По выбранной работе";

    const workModes = assignments.map((a) => {
      const rawMode = String(a.checkMode || "").toUpperCase();
      if (rawMode === "THEORY_ONLY" || rawMode === "PRACTICE_ONLY" || rawMode === "SINGLE") {
        return rawMode;
      }
      if (a.splitTheoryPractice === false) {
        return "SINGLE";
      }
      return "BOTH";
    });

    const hasSplitWork = workModes.some((m) => m === "BOTH");

    let topHeaderHtml = `
      <tr>
        <th rowspan="${hasSplitWork ? 2 : 1}">№</th>
        <th rowspan="${hasSplitWork ? 2 : 1}" class="left">Студент</th>
        <th rowspan="${hasSplitWork ? 2 : 1}" class="att-col">Посещаемость<br><small>${attHeaderSub}</small></th>
    `;

    let subHeaderHtml = `<tr>`;

    assignments.forEach((a, i) => {
      const mode = workModes[i];
      const isSplit = mode === "BOTH";
      const prefix = a.workType === "LAB" ? "Лаба" : "Практика";
      const titleText = a.title ? escapeHtml(a.title) : `${prefix} №${a.workNumber}`;
      const dateText = a.sessionDate ? `<small>${escapeHtml(a.sessionDate)}</small>` : "";
      const delBtn = `<button type="button" class="del-btn del-work-btn" data-assignment-id="${a.id}" title="Удалить работу">&times;</button>`;

      topHeaderHtml += `
        <th colspan="${isSplit ? 2 : 1}" rowspan="${!isSplit && hasSplitWork ? 2 : 1}" class="work-col">
          <div class="col-head-top">
            <span>${prefix} №${a.workNumber}</span>
            ${delBtn}
          </div>
          <div><small>${titleText}</small></div>
          ${dateText ? `<div>${dateText}</div>` : ""}
        </th>
      `;

      if (isSplit) {
        subHeaderHtml += `<th>Теория</th><th>Практика</th>`;
      }
    });

    topHeaderHtml += `</tr>`;
    subHeaderHtml += `</tr>`;

    const gradeOptionsHtml = (selectedVal) => {
      const cur = selectedVal == null ? "" : String(selectedVal);
      return `
        <option value="" ${cur === "" ? "selected" : ""}>—</option>
        <option value="5" ${cur === "5" ? "selected" : ""}>5</option>
        <option value="4" ${cur === "4" ? "selected" : ""}>4</option>
        <option value="3" ${cur === "3" ? "selected" : ""}>3</option>
        <option value="2" ${cur === "2" ? "selected" : ""}>2</option>
      `;
    };

    let bodyHtml = "";
    students.forEach((st, idx) => {
      const markRow = board.assignmentMarks?.[st.id] || {};
      const attRow = board.attendance?.[st.id] || {};

      let isPresent = false;
      if (activeAssignmentId) {
        const m = markRow[activeAssignmentId] || {};
        isPresent = Boolean(m.attended);
      } else if (activeSessionId) {
        isPresent = Boolean(attRow[activeSessionId]);
      }

      const attCellHtml = `<input type="checkbox" class="att-cb" data-session-id="${activeSessionId}" data-assignment-id="${activeAssignmentId}" data-student-id="${st.id}" ${isPresent ? "checked" : ""} />`;

      bodyHtml += `
        <tr>
          <td>${idx + 1}</td>
          <td class="left student-cell">
            <span class="student-link" data-student-id="${st.id}" data-student-name="${escapeHtml(st.fullName)}" title="Нажмите для карточки и привязки карты">${escapeHtml(st.fullName)}</span>
          </td>
          <td class="att-cell">
            ${attCellHtml}
          </td>
      `;

      assignments.forEach((a, i) => {
        const mode = workModes[i];
        const showGrades = Boolean(a.enableGrades);
        const m = markRow[a.id] || {
          theoryPassed: false,
          practicePassed: false,
          attended: false,
          theoryGrade: null,
          practiceGrade: null,
          grade: null
        };

        if (mode === "BOTH") {
          const tGradeVal = m.theoryGrade ?? m.grade ?? null;
          const pGradeVal = m.practiceGrade ?? m.grade ?? null;
          bodyHtml += `
            <td>
              <div class="cell-check-wrap">
                <input type="checkbox" class="work-cb theory-cb" data-assignment-id="${a.id}" data-student-id="${st.id}" data-part="THEORY" ${m.theoryPassed ? "checked" : ""} />
                ${showGrades ? `<select class="mini-grade-select" data-assignment-id="${a.id}" data-student-id="${st.id}" data-part="THEORY" title="Оценка за теорию (2-5)">${gradeOptionsHtml(tGradeVal)}</select>` : ""}
              </div>
            </td>
            <td>
              <div class="cell-check-wrap">
                <input type="checkbox" class="work-cb practice-cb" data-assignment-id="${a.id}" data-student-id="${st.id}" data-part="PRACTICE" ${m.practicePassed ? "checked" : ""} />
                ${showGrades ? `<select class="mini-grade-select" data-assignment-id="${a.id}" data-student-id="${st.id}" data-part="PRACTICE" title="Оценка за практику (2-5)">${gradeOptionsHtml(pGradeVal)}</select>` : ""}
              </div>
            </td>
          `;
        } else {
          const part = mode === "PRACTICE_ONLY" ? "PRACTICE" : "THEORY";
          const passed = part === "PRACTICE"
            ? Boolean(m.practicePassed)
            : Boolean(m.theoryPassed);
          const gradeVal = part === "PRACTICE"
            ? (m.practiceGrade ?? m.grade ?? null)
            : (m.theoryGrade ?? m.grade ?? null);

          bodyHtml += `
            <td>
              <div class="cell-check-wrap">
                <input type="checkbox" class="work-cb ${part === "PRACTICE" ? "practice-cb" : "theory-cb"}" data-assignment-id="${a.id}" data-student-id="${st.id}" data-part="${part}" ${passed ? "checked" : ""} />
                ${showGrades ? `<select class="mini-grade-select" data-assignment-id="${a.id}" data-student-id="${st.id}" data-part="${part}" title="Оценка (2-5)">${gradeOptionsHtml(gradeVal)}</select>` : ""}
              </div>
            </td>
          `;
        }
      });

      bodyHtml += `</tr>`;
    });

    table.innerHTML = `<thead>${topHeaderHtml}${hasSplitWork ? subHeaderHtml : ""}</thead><tbody>${bodyHtml}</tbody>`;

    table.querySelectorAll(".student-link").forEach((node) => {
      node.addEventListener("click", () => callbacks.onStudentClick(Number(node.dataset.studentId)));
    });

    table.querySelectorAll(".del-work-btn").forEach((btn) => {
      btn.addEventListener("click", (e) => {
        e.stopPropagation();
        callbacks.onDeleteAssignment?.(Number(btn.dataset.assignmentId));
      });
    });

    table.querySelectorAll(".att-cb").forEach((cb) => {
      cb.addEventListener("change", () =>
        callbacks.onAttendanceToggle(
          Number(cb.dataset.sessionId || 0),
          Number(cb.dataset.assignmentId || 0),
          Number(cb.dataset.studentId),
          cb.checked
        )
      );
    });

    table.querySelectorAll(".work-cb").forEach((cb) => {
      cb.addEventListener("change", () =>
        callbacks.onWorkToggle(
          Number(cb.dataset.assignmentId),
          Number(cb.dataset.studentId),
          cb.dataset.part,
          cb.checked
        )
      );
    });

    table.querySelectorAll(".mini-grade-select").forEach((sel) => {
      sel.addEventListener("change", () => {
        const val = sel.value === "" ? null : Number(sel.value);
        callbacks.onGradeChange?.(
          Number(sel.dataset.assignmentId),
          Number(sel.dataset.studentId),
          sel.dataset.part,
          val
        );
      });
    });
  }
};

function escapeHtml(str) {
  return String(str ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll("\"", "&quot;");
}