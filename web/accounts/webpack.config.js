const path = require('path');
const HtmlWebpackPlugin = require('html-webpack-plugin');
const { container } = require('webpack');
const { dependencies } = require('./package.json');

const { ModuleFederationPlugin } = container;
const singleton = (name) => ({ singleton: true, requiredVersion: dependencies[name] || false });

module.exports = (_env, argv) => ({
  entry: './src/index.ts',
  output: {
    path: path.resolve(__dirname, 'dist'),
    // The shell loads remoteEntry.js from here, so in production this must be the public URL.
    publicPath: argv.mode === 'production' ? 'auto' : 'http://localhost:3001/',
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
      name: 'accounts',
      filename: 'remoteEntry.js',
      exposes: { './AccountsApp': './src/AccountsApp.tsx' },
      shared: {
        react: singleton('react'),
        'react-dom': singleton('react-dom'),
        'react-router-dom': singleton('react-router-dom'),
        'react-redux': singleton('react-redux'),
        '@reduxjs/toolkit': singleton('@reduxjs/toolkit'),
        '@harbour/shared': { singleton: true, requiredVersion: false },
      },
    }),
    // Lets the remote run on its own (http://localhost:3001) for isolated development.
    new HtmlWebpackPlugin({ template: './public/index.html' }),
  ],
  devServer: {
    port: 3001,
    historyApiFallback: true,
    hot: true,
    headers: { 'Access-Control-Allow-Origin': '*' }, // the shell (port 3000) fetches remoteEntry.js cross-origin
    proxy: [{ context: ['/api'], target: 'http://localhost:8080' }],
  },
});
