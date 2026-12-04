package com.example.journal.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.example.journal.model.Student;

public class StudentDao {
    
// Метод сохранения нового студента в БД
    public void save(Student student) throws SQLException {
        String sql = "INSERT INTO students (full_name, group_name, card_id) VALUES (?, ?, ?)";

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {

            statement.setString(1, student.getFullName());
            statement.setString(2, student.getGroupName());
            statement.setString(3, student.getCardId());

            statement.executeUpdate();
        }
    }
    
    
    // Возвращем список всех студентов из БД. 
    // ResultSet для построчного чтения данных через курсор
    
    public List<Student> findAll() throws SQLException {
        List<Student> students = new ArrayList<>();
        String sql = "SELECT id, full_name, group_name, card_id FROM students";

        try (Connection connection = DatabaseConnection.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {

            while (resultSet.next()) {
                students.add(mapRow(resultSet));
            }
        }
        return students;
    }

    public Optional<Student> findById(Long id) throws SQLException {
        String sql = "SELECT id, full_name, group_name, card_id FROM students WHERE id = ?";

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {

            statement.setLong(1, id);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    return Optional.of(mapRow(resultSet));
                }
            }
        }
        return Optional.empty();
    }

    public Optional<Student> findByCardId(String cardId) throws SQLException {
        String sql = "SELECT id, full_name, group_name, card_id FROM students WHERE card_id = ?";

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {

            statement.setString(1, cardId);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    return Optional.of(mapRow(resultSet));
                }
            }
        }
        return Optional.empty();
    }

    public void updateCardId(Long studentId, String cardId) throws SQLException {
        String sql = "UPDATE students SET card_id = ? WHERE id = ?";

        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {

            statement.setString(1, cardId);
            statement.setLong(2, studentId);
            int updated = statement.executeUpdate();
            if (updated == 0) {
                throw new SQLException("Студент с ID " + studentId + " не найден");
            }
        }
    }

    private Student mapRow(ResultSet resultSet) throws SQLException {
        Long id = resultSet.getLong("id");
        String fullName = resultSet.getString("full_name");
        String groupName = resultSet.getString("group_name");
        String cardId = resultSet.getString("card_id");
        return new Student(id, fullName, groupName, cardId);
    }
}