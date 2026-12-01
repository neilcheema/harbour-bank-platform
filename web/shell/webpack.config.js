const path = require('path');
const HtmlWebpackPlugin = require('html-webpack-plugin');
const { container } = require('webpack');
const { dependencies } = require('./package.json');

const { ModuleFederationPlugin } = container;
const ACCOUNTS_URL = process.env.ACCOUNTS_URL || 'http://localhost:3001';

// Anything listed here is loaded ONCE and shared by the host and every remote. Two copies of
// react or react-redux would break hooks and context (the store would not be found).
const singleton = (name) => ({ singleton: true, requiredVersion: dependencies[name] || false });

module.exports = {
  entry: './src/index.ts',
  output: {
    path: path.resolve(__dirname, 'dist'),
    publicPath: 'auto',
    filename: '[name].[contenthash].js',
    clean: true,
  },
  resolve: { extensions: ['.tsx', '.ts', '.js'] },
  module: {
    rules: [
      { test: /\.tsx?$/, loader: 'ts-loader', options: { transpileOnly: true } },
      { test: /\.css$/, use: ['style-loader', 'css-loader'] },
    ],
  },
  plugins: [
    new ModuleFederationPlugin({
      name: 'shell',
      remotes: {
        accounts: `accounts@${ACCOUNTS_URL}/remoteEntry.js`,
      },
      shared: {
        react: singleton('react'),
        'react-dom': singleton('react-dom'),
        'react-router-dom': singleton('react-router-dom'),
        'react-redux': singleton('react-redux'),
        '@reduxjs/toolkit': singleton('@reduxjs/toolkit'),
        '@harbour/shared': { singleton: true, requiredVersion: false },
      },
    }),
    new HtmlWebpackPlugin({ template: './public/index.html' }),
  ],
  devServer: {
    port: 3000,
    historyApiFallback: true,
    hot: true,
    // Same-origin calls to /api/... reach the Spring Boot app, so no CORS is needed in development.
    proxy: [{ context: ['/api'], target: 'http://localhost:8080' }],
  },
};
