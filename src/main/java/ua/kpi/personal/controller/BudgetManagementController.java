
package ua.kpi.personal.controller;

import ua.kpi.personal.model.User;
import ua.kpi.personal.model.access.BudgetAccess;
import ua.kpi.personal.model.access.SharedBudget;
import ua.kpi.personal.repo.UserDao;
import ua.kpi.personal.service.BudgetAccessService;
import ua.kpi.personal.state.ApplicationSession;
import ua.kpi.personal.util.Alerts;

import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.scene.control.*;

import java.util.List;
import java.util.Objects;

public class BudgetManagementController {

    // FXML-елементи
    @FXML private ChoiceBox<SharedBudget> budgetsChoiceBox;
    @FXML private TextField budgetNameField;
    @FXML private ListView<BudgetAccess> membersListView;
    @FXML private TextField memberIdentifierField;
    @FXML private ChoiceBox<String> memberRoleChoiceBox;
    @FXML private Label statusLabel;
    @FXML private Button addMemberButton;
    @FXML private Button updateRoleButton;
    @FXML private Button removeMemberButton;

    private final ApplicationSession session =
            ApplicationSession.getInstance();

    private final BudgetAccessService budgetAccessService =
            session.getBudgetAccessService();

    private final UserDao userDao = new UserDao();

    private final ObservableList<BudgetAccess> membersList =
            FXCollections.observableArrayList();

    private final ObservableList<String> rolesList =
            FXCollections.observableArrayList(
                    BudgetAccess.ROLE_OWNER,
                    BudgetAccess.ROLE_EDITOR,
                    BudgetAccess.ROLE_VIEWER
            );

    @FXML
    public void initialize() {

        memberRoleChoiceBox.setItems(rolesList);
        memberRoleChoiceBox.getSelectionModel()
                .select(BudgetAccess.ROLE_VIEWER);

        membersListView.setItems(membersList);

        // Відображення імені користувача та його ролі
        membersListView.setCellFactory(lv ->
                new ListCell<BudgetAccess>() {

                    @Override
                    protected void updateItem(
                            BudgetAccess item,
                            boolean empty) {

                        super.updateItem(item, empty);

                        if (empty || item == null) {
                            setText(null);
                            return;
                        }

                        User user = userDao.findById(
                                item.getUserId()
                        );

                        String userName = user != null
                                ? user.getUsername()
                                : "Невідомий користувач";

                        setText(
                                userName + " (" +
                                        item.getAccessRole() + ")"
                        );
                    }
                }
        );

        // ВАЖЛИВО: спочатку обробник, потім завантаження
        budgetsChoiceBox.getSelectionModel()
                .selectedItemProperty()
                .addListener((obs, oldValue, newValue) -> {

                    if (newValue != null) {
                        handleBudgetSelection(newValue);
                    } else {
                        membersList.clear();
                        statusLabel.setText(
                                "Виберіть або створіть бюджет."
                        );
                        disableMemberControls();
                    }
                });

        // Вибір учасника
        membersListView.getSelectionModel()
                .selectedItemProperty()
                .addListener((obs, oldValue, newValue) -> {
                    updateMemberActionButtons();
                });

        // Оновлення кнопок під час зміни ролі
        memberRoleChoiceBox.getSelectionModel()
                .selectedItemProperty()
                .addListener((obs, oldValue, newValue) -> {
                    updateMemberActionButtons();
                });

        disableMemberControls();

        // Завантаження доступних бюджетів
        loadBudgets();
    }

    // Завантаження бюджетів користувача
    private void loadBudgets() {

        User currentUser = session.getCurrentUser();

        if (currentUser == null ||
                currentUser.getId() == null) {

            budgetsChoiceBox.getItems().clear();
            membersList.clear();

            statusLabel.setText(
                    "Користувач не авторизований."
            );

            disableMemberControls();
            return;
        }

        Long userId = currentUser.getId();

        List<SharedBudget> budgets =
                session.getSharedBudgetDao()
                        .findBudgetsByUserId(userId);

        Long activeBudgetId =
                session.getCurrentBudgetId();

        budgetsChoiceBox.setItems(
                FXCollections.observableArrayList(budgets)
        );

        SharedBudget selectedBudget = null;

        // Спочатку шукаємо активний бюджет
        if (activeBudgetId != null) {

            selectedBudget = budgets.stream()
                    .filter(b ->
                            Objects.equals(
                                    b.getId(),
                                    activeBudgetId
                            )
                    )
                    .findFirst()
                    .orElse(null);
        }

        // Якщо активного немає, беремо перший доступний
        if (selectedBudget == null && !budgets.isEmpty()) {
            selectedBudget = budgets.get(0);
        }

        if (selectedBudget != null) {

            budgetsChoiceBox.getSelectionModel()
                    .select(selectedBudget);

            // Гарантоване оновлення навіть при повторному виборі
            handleBudgetSelection(selectedBudget);

        } else {

            membersList.clear();

            statusLabel.setText(
                    "Виберіть або створіть бюджет."
            );

            disableMemberControls();
        }
    }

    // Обробка вибору активного бюджету
    private void handleBudgetSelection(
            SharedBudget selectedBudget) {

        if (selectedBudget == null) {
            return;
        }

        try {

            // Перемикаємо активний бюджет у сесії
            budgetAccessService.switchActiveBudget(
                    selectedBudget.getId()
            );

            // Завантажуємо учасників
            updateMembersList(
                    selectedBudget.getId()
            );

            // Оновлюємо доступність кнопок
            updateControlsState();

            // Відображаємо вибраний бюджет і роль
            statusLabel.setText(
                    "Обрано: " +
                            selectedBudget.getName() +
                            " (Ваша роль: " +
                            session.getCurrentBudgetAccessState()
                                    .getDisplayRole() +
                            ")"
            );

        } catch (Exception e) {

            membersList.clear();
            disableMemberControls();

            statusLabel.setText(
                    "Не вдалося завантажити бюджет."
            );

            System.err.println(
                    "Помилка вибору бюджету: " +
                            e.getMessage()
            );

            e.printStackTrace();
        }
    }

    // Завантаження учасників бюджету
    private void updateMembersList(Long budgetId) {

        membersList.clear();

        if (budgetId == null) {
            return;
        }

        List<BudgetAccess> members =
                budgetAccessService
                        .findMembersByBudgetId(budgetId);

        if (members != null) {
            membersList.addAll(members);
        }

        // Якщо власник відсутній у таблиці доступів,
        // показуємо його за даними самого бюджету.
        SharedBudget selectedBudget =
                budgetsChoiceBox.getSelectionModel()
                        .getSelectedItem();

        if (selectedBudget != null &&
                selectedBudget.getOwnerId() != null) {

            Long ownerId = selectedBudget.getOwnerId();

            boolean ownerPresent = membersList.stream()
                    .anyMatch(member ->
                            Objects.equals(
                                    member.getUserId(),
                                    ownerId
                            )
                    );

            if (!ownerPresent) {

                BudgetAccess ownerAccess =
                        new BudgetAccess();

                ownerAccess.setBudgetId(budgetId);
                ownerAccess.setUserId(ownerId);
                ownerAccess.setAccessRole(
                        BudgetAccess.ROLE_OWNER
                );

                membersList.add(0, ownerAccess);
            }
        }

        membersListView.refresh();
    }

    // Оновлення стану полів керування
    private void updateControlsState() {

        SharedBudget selectedBudget =
                budgetsChoiceBox.getSelectionModel()
                        .getSelectedItem();

        boolean hasBudget = selectedBudget != null;

        boolean canManage = hasBudget &&
                session.getCurrentBudgetAccessState()
                        .canManageUsers();

        memberIdentifierField.setDisable(!canManage);
        memberRoleChoiceBox.setDisable(!canManage);
        addMemberButton.setDisable(!canManage);

        updateMemberActionButtons();
    }

    // Доступність кнопок для вибраного учасника
    private void updateMemberActionButtons() {

        SharedBudget selectedBudget =
                budgetsChoiceBox.getSelectionModel()
                        .getSelectedItem();

        BudgetAccess selectedMember =
                membersListView.getSelectionModel()
                        .getSelectedItem();

        boolean canManage = selectedBudget != null &&
                session.getCurrentBudgetAccessState()
                        .canManageUsers();

        boolean hasMember = selectedMember != null;

        boolean isOwner = hasMember &&
                Objects.equals(
                        selectedBudget.getOwnerId(),
                        selectedMember.getUserId()
                );

        updateRoleButton.setDisable(
                !canManage || !hasMember || isOwner
        );

        removeMemberButton.setDisable(
                !canManage || !hasMember || isOwner
        );
    }

    // Вимкнення полів керування
    private void disableMemberControls() {

        memberIdentifierField.setDisable(true);
        memberRoleChoiceBox.setDisable(true);
        addMemberButton.setDisable(true);
        updateRoleButton.setDisable(true);
        removeMemberButton.setDisable(true);
    }

    // Створення нового бюджету
    @FXML
    private void createBudget() {

        String name = budgetNameField.getText().trim();

        if (name.isEmpty()) {

            Alerts.showError(
                    "Помилка",
                    "Назва бюджету не може бути порожньою."
            );

            return;
        }

        User currentUser = session.getCurrentUser();

        if (currentUser == null) {
            Alerts.showError(
                    "Помилка",
                    "Користувач не авторизований."
            );
            return;
        }

        SharedBudget newBudget =
                budgetAccessService.createSharedBudget(
                        name,
                        currentUser.getId()
                );

        if (newBudget != null) {

            budgetNameField.clear();

            loadBudgets();

            // Автоматично вибираємо новий бюджет
            for (SharedBudget budget :
                    budgetsChoiceBox.getItems()) {

                if (Objects.equals(
                        budget.getId(),
                        newBudget.getId())) {

                    budgetsChoiceBox.getSelectionModel()
                            .select(budget);

                    handleBudgetSelection(budget);
                    break;
                }
            }

        } else {

            Alerts.showError(
                    "Помилка",
                    "Не вдалося створити бюджет."
            );
        }
    }

    // Додавання нового учасника
    @FXML
    private void addMember() {

        SharedBudget selectedBudget =
                budgetsChoiceBox.getSelectionModel()
                        .getSelectedItem();

        if (selectedBudget == null ||
                !session.getCurrentBudgetAccessState()
                        .canManageUsers()) {

            Alerts.showError(
                    "Помилка",
                    "Немає прав для керування учасниками."
            );
            return;
        }

        Long currentBudgetId =
                selectedBudget.getId();

        String identifier =
                memberIdentifierField.getText().trim();

        String role =
                memberRoleChoiceBox.getSelectionModel()
                        .getSelectedItem();

        if (identifier.isEmpty() || role == null) {

            Alerts.showWarning(
                    "Попередження",
                    "Введіть логін або email та оберіть роль."
            );
            return;
        }

        User targetUser =
                userDao.findByUsernameOrEmail(identifier);

        if (targetUser == null) {

            Alerts.showError(
                    "Помилка",
                    "Користувача з таким логіном/email не знайдено."
            );
            return;
        }

        if (Objects.equals(
                targetUser.getId(),
                selectedBudget.getOwnerId())) {

            Alerts.showWarning(
                    "Попередження",
                    "Цей користувач уже є власником бюджету."
            );
            return;
        }

        // Роль OWNER не призначаємо через додавання учасника
        if (BudgetAccess.ROLE_OWNER.equals(role)) {

            Alerts.showWarning(
                    "Попередження",
                    "Для учасника оберіть роль EDITOR або VIEWER."
            );
            return;
        }

        if (budgetAccessService.addOrUpdateMember(
                currentBudgetId,
                targetUser.getId(),
                role)) {

            memberIdentifierField.clear();

            updateMembersList(currentBudgetId);
            updateControlsState();

            statusLabel.setText(
                    "Користувача " +
                            targetUser.getUsername() +
                            " додано або оновлено (роль: " +
                            role + ")."
            );

        } else {

            Alerts.showError(
                    "Помилка",
                    "Не вдалося додати учасника."
            );
        }
    }

    // Видалення учасника
    @FXML
    private void removeMember() {

        SharedBudget selectedBudget =
                budgetsChoiceBox.getSelectionModel()
                        .getSelectedItem();

        BudgetAccess selectedAccess =
                membersListView.getSelectionModel()
                        .getSelectedItem();

        if (selectedBudget == null ||
                selectedAccess == null) {
            return;
        }

        if (!session.getCurrentBudgetAccessState()
                .canManageUsers()) {
            Alerts.showError(
                    "Помилка",
                    "Немає прав для видалення учасників."
            );
            return;
        }

        Long currentBudgetId =
                selectedBudget.getId();

        Long targetUserId =
                selectedAccess.getUserId();

        if (Objects.equals(
                targetUserId,
                selectedBudget.getOwnerId())) {

            Alerts.showError(
                    "Помилка",
                    "Власника бюджету видаляти не можна."
            );
            return;
        }

        boolean confirmed = Alerts.showConfirmation(
                "Підтвердження",
                "Ви впевнені, що хочете видалити цього учасника?"
        );

        if (!confirmed) {
            return;
        }

        if (budgetAccessService.removeMember(
                currentBudgetId,
                targetUserId)) {

            updateMembersList(currentBudgetId);
            updateControlsState();

            statusLabel.setText(
                    "Учасника успішно видалено."
            );

        } else {

            Alerts.showError(
                    "Помилка",
                    "Не вдалося видалити учасника."
            );
        }
    }

    // Зміна ролі учасника
    @FXML
    private void updateRole() {

        SharedBudget selectedBudget =
                budgetsChoiceBox.getSelectionModel()
                        .getSelectedItem();

        BudgetAccess selectedAccess =
                membersListView.getSelectionModel()
                        .getSelectedItem();

        String newRole =
                memberRoleChoiceBox.getSelectionModel()
                        .getSelectedItem();

        if (selectedBudget == null ||
                selectedAccess == null ||
                newRole == null) {

            Alerts.showWarning(
                    "Попередження",
                    "Оберіть учасника та нову роль."
            );
            return;
        }

        if (!session.getCurrentBudgetAccessState()
                .canManageUsers()) {

            Alerts.showError(
                    "Помилка",
                    "Немає прав для зміни ролі."
            );
            return;
        }

        Long targetUserId =
                selectedAccess.getUserId();

        if (Objects.equals(
                targetUserId,
                selectedBudget.getOwnerId())) {

            Alerts.showError(
                    "Помилка",
                    "Не можна змінити роль власника бюджету."
            );
            return;
        }

        if (BudgetAccess.ROLE_OWNER.equals(newRole)) {

            Alerts.showWarning(
                    "Попередження",
                    "Оберіть роль EDITOR або VIEWER."
            );
            return;
        }

        Long currentBudgetId =
                selectedBudget.getId();

        if (budgetAccessService.addOrUpdateMember(
                currentBudgetId,
                targetUserId,
                newRole)) {

            updateMembersList(currentBudgetId);
            updateControlsState();

            statusLabel.setText(
                    "Роль учасника змінено на " +
                            newRole + "."
            );

        } else {

            Alerts.showError(
                    "Помилка",
                    "Не вдалося оновити роль."
            );
        }
    }
}
