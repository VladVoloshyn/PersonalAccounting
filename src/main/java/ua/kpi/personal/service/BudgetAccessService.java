
package ua.kpi.personal.service;

import ua.kpi.personal.state.BudgetAccessState;
import ua.kpi.personal.state.EditorState;
import ua.kpi.personal.state.NoAccessState;
import ua.kpi.personal.state.OwnerState;
import ua.kpi.personal.state.ViewerState;

import ua.kpi.personal.model.User;
import ua.kpi.personal.model.access.BudgetAccess;
import ua.kpi.personal.model.access.SharedBudget;

import ua.kpi.personal.repo.BudgetAccessDao;
import ua.kpi.personal.repo.SharedBudgetDao;

import ua.kpi.personal.state.ApplicationSession;

import java.util.List;
import java.util.Objects;

public class BudgetAccessService {

    private final BudgetAccessDao accessDao;
    private final SharedBudgetDao budgetDao;
    private final ApplicationSession session;

    public BudgetAccessService(
            BudgetAccessDao accessDao,
            SharedBudgetDao budgetDao,
            ApplicationSession session) {

        this.accessDao = accessDao;
        this.budgetDao = budgetDao;
        this.session = session;
    }

    // Отримання учасників бюджету
    public List<BudgetAccess> findMembersByBudgetId(Long budgetId) {

        if (budgetId == null) {
            return List.of();
        }

        User currentUser = session.getCurrentUser();

        if (currentUser == null ||
                !determineAccessState(budgetId, currentUser.getId())
                        .canViewBudget()) {

            throw new SecurityException(
                    "Недостатньо прав для перегляду учасників бюджету."
            );
        }

        return accessDao.findMembersByBudgetId(budgetId);
    }

    // Визначення ролі користувача в конкретному бюджеті
    public BudgetAccessState determineAccessState(
            Long budgetId,
            Long userId) {

        if (budgetId == null || userId == null) {
            return new NoAccessState();
        }

        SharedBudget budget = budgetDao.findById(budgetId);

        if (budget == null) {
            return new NoAccessState();
        }

        // Власник визначається через owner_id бюджету
        if (Objects.equals(budget.getOwnerId(), userId)) {
            return new OwnerState();
        }

        BudgetAccess access =
                accessDao.findAccessByBudgetAndUser(
                        budgetId,
                        userId
                );

        if (access == null) {
            return new NoAccessState();
        }

        String role = access.getAccessRole();

        if (BudgetAccess.ROLE_EDITOR.equals(role)) {
            return new EditorState();
        }

        if (BudgetAccess.ROLE_VIEWER.equals(role)) {
            return new ViewerState();
        }

        // OWNER не можна отримати через запис доступу
        // без відповідності owner_id бюджету
        return new NoAccessState();
    }

    // Перемикання активного бюджету
    public void switchActiveBudget(Long budgetId) {

        User currentUser = session.getCurrentUser();

        if (currentUser == null || budgetId == null) {
            throw new IllegalStateException(
                    "Користувач не авторизований або бюджет не обрано."
            );
        }

        BudgetAccessState newState =
                determineAccessState(
                        budgetId,
                        currentUser.getId()
                );

        if (!newState.canViewBudget()) {
            throw new SecurityException(
                    "У вас немає доступу до вибраного бюджету."
            );
        }

        session.setCurrentBudgetId(budgetId);
        session.setCurrentBudgetAccessState(newState);

        System.out.printf(
                "Сесія оновлена: BudgetID=%d, Роль: %s%n",
                budgetId,
                newState.getDisplayRole()
        );
    }

    // Створення спільного бюджету
    public SharedBudget createSharedBudget(
            String name,
            Long ownerId) {

        User currentUser = session.getCurrentUser();

        if (currentUser == null ||
                !Objects.equals(currentUser.getId(), ownerId)) {

            throw new SecurityException(
                    "Створювати бюджет можна тільки від власного імені."
            );
        }

        if (name == null || name.trim().isEmpty()) {
            throw new IllegalArgumentException(
                    "Назва бюджету не може бути порожньою."
            );
        }

        SharedBudget budget = new SharedBudget();

        budget.setName(name.trim());
        budget.setOwnerId(ownerId);

        budget = budgetDao.create(budget);

        if (budget == null || budget.getId() == null) {
            return null;
        }

        // Створюємо запис доступу власника
        BudgetAccess ownerAccess = new BudgetAccess();

        ownerAccess.setBudgetId(budget.getId());
        ownerAccess.setUserId(ownerId);
        ownerAccess.setAccessRole(BudgetAccess.ROLE_OWNER);

        if (accessDao.save(ownerAccess) == null) {
            throw new IllegalStateException(
                    "Бюджет створено, але не вдалося записати права власника."
            );
        }

        switchActiveBudget(budget.getId());

        return budget;
    }

    // Додавання учасника або оновлення його ролі
    public boolean addOrUpdateMember(
            Long budgetId,
            Long targetUserId,
            String role) {

        if (!canManageBudget(budgetId)) {
            System.err.println(
                    "Недостатньо прав для керування учасниками бюджету."
            );
            return false;
        }

        if (targetUserId == null || role == null) {
            return false;
        }

        SharedBudget budget = budgetDao.findById(budgetId);

        if (budget == null) {
            return false;
        }

        // Забороняємо змінювати роль власника
        if (Objects.equals(budget.getOwnerId(), targetUserId)) {
            System.err.println(
                    "Не можна змінити роль власника бюджету."
            );
            return false;
        }

        // Дозволяємо тільки EDITOR або VIEWER
        if (!BudgetAccess.ROLE_EDITOR.equals(role) &&
                !BudgetAccess.ROLE_VIEWER.equals(role)) {

            System.err.println(
                    "Некоректна роль учасника: " + role
            );
            return false;
        }

        BudgetAccess access =
                accessDao.findAccessByBudgetAndUser(
                        budgetId,
                        targetUserId
                );

        if (access == null) {

            access = new BudgetAccess();

            access.setBudgetId(budgetId);
            access.setUserId(targetUserId);
        }

        access.setAccessRole(role);

        return accessDao.save(access) != null;
    }

    // Видалення учасника бюджету
    public boolean removeMember(
            Long budgetId,
            Long targetUserId) {

        if (!canManageBudget(budgetId)) {
            System.err.println(
                    "Недостатньо прав для видалення учасників."
            );
            return false;
        }

        if (targetUserId == null) {
            return false;
        }

        SharedBudget budget = budgetDao.findById(budgetId);

        if (budget == null) {
            return false;
        }

        // Власника бюджету видаляти заборонено
        if (Objects.equals(
                budget.getOwnerId(),
                targetUserId)) {

            System.err.println(
                    "Не можна видалити власника бюджету."
            );
            return false;
        }

        return accessDao.delete(
                budgetId,
                targetUserId
        );
    }

    // Перевірка прав на керування конкретним бюджетом
    private boolean canManageBudget(Long budgetId) {

        User currentUser = session.getCurrentUser();

        if (currentUser == null || budgetId == null) {
            return false;
        }

        if (!Objects.equals(
                session.getCurrentBudgetId(),
                budgetId)) {
            return false;
        }

        BudgetAccessState accessState =
                determineAccessState(
                        budgetId,
                        currentUser.getId()
                );

        return accessState.canManageUsers();
    }
}
